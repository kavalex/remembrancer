package kavalex.remembrancer.decision;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import ai.onnxruntime.ValueInfo;
import lombok.extern.slf4j.Slf4j;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Обёртка над ONNX Runtime для модели GLiNER2.5-Decide (шаг 03-01).
 *
 * <p>Скрывает вендорные типы {@code ai.onnxruntime.*} за своим API (ENGINEERING §1:
 * вендорные типы не выставляются наружу как Spring-бины и не протекают в публичные API).
 * Загружает модель один раз ({@link #open(Path, int)}) и прогревает её ({@link #warmUp()})
 * до первого запроса — шаги 03-02 (tokenizer) и 03-03 (DecisionService) строятся на этом
 * сессионном фундаменте.
 *
 * <p><b>Fail-fast</b> (D-FAIL-FAST, FR-JEV-06): отсутствующий файл, повреждённый ONNX или
 * ошибка ORT → {@link IllegalStateException} с путём и подсказкой. Полный pre-flight — Phase 6.
 *
 * <p><b>Жизненный цикл:</b> {@link OrtEnvironment} — JVM-wide singleton ORT, поэтому он не
 * закрывается здесь (закрытие сломало бы последующие {@code getEnvironment()}); закрывается
 * только {@link OrtSession}, которой владеет этот объект. Создание ленивое
 * ({@code @Lazy}-бин, см. {@code DecisionModelConfig}) и запускается из
 * {@code DecisionModelInitializer}, чтобы отсутствие файла модели не роняло контекст.
 */
@Slf4j
public final class DecisionModel implements AutoCloseable {

    /**
     * Заглушка для динамических измерений формы входа при warm-up (spike 00/08: S=64 —
     * опорная длина). ORT помечает динамические измерения значениями &le; 0.
     */
    private static final long WARMUP_DYNAMIC_DIM = 8;

    /**
     * Число итераций warm-up для стабилизации первых прогонов ORT.
     */
    private static final int WARMUP_ITERATIONS = 3;

    /** Имя входа id токенов (зафиксировано логом IO сессии, шаг 03-01). */
    private static final String INPUT_IDS = "input_ids";

    /** Имя входа маски внимания (шаг 03-01). */
    private static final String ATTENTION_MASK = "attention_mask";

    /** Имя входа позиций маркеров {@code [L]} (шаг 03-01). */
    private static final String MARKER_POSITIONS = "marker_positions";

    /** Имя выхода логитов (шаг 03-01). */
    private static final String LOGITS = "logits";

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final long loadMs;

    private DecisionModel(OrtEnvironment environment, OrtSession session, long loadMs) {
        this.environment = environment;
        this.session = session;
        this.loadMs = loadMs;
    }

    /**
     * Открывает модель из файла. Fail-fast: файл обязан существовать и быть обычным файлом,
     * иначе — {@link IllegalStateException} с путём и подсказкой по скачиванию.
     *
     * @param modelPath абсолютный путь к {@code model_fp16.onnx}; рядом обязателен файл внешних
     *                  весов {@code model_fp16.onnx_data}
     * @param threads   число intra-op потоков CPU (spike 00/08: 1)
     */
    public static DecisionModel open(Path modelPath, int threads) {
        Path path = modelPath.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("Модель GLiNER2.5-Decide не найдена: " + path
                    + ". Скачайте onnx-community/GLiNER2.5-Decide-ONNX (Apache-2.0) и положите "
                    + "model_fp16.onnx вместе с model_fp16.onnx_data в <workspace>/models/decision/ "
                    + "(см. README.md в этом каталоге)");
        }

        long start = System.nanoTime();
        OrtEnvironment environment = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        OrtSession session;
        try {
            options.setIntraOpNumThreads(threads);
            options.setInterOpNumThreads(1);
            session = environment.createSession(path.toString(), options);
        } catch (OrtException e) {
            throw new IllegalStateException("Не удалось загрузить ONNX-модель GLiNER2.5-Decide: " + path
                    + " (файл повреждён или несовместим с ONNX Runtime " + environment.getVersion() + ")", e);
        } finally {
            options.close();
        }

        long loadMs = (System.nanoTime() - start) / 1_000_000;
        log.info("GLiNER2.5-Decide загружена: path={}, load_ms={}", path, loadMs);
        return new DecisionModel(environment, session, loadMs);
    }

    /**
     * Резолвит настроенный путь к модели: абсолютный — как есть, относительный — от корня
     * workspace. Единственная точка согласования размещения (ENGINEERING §3.3, §8).
     */
    public static Path resolve(Path workspaceRoot, String configuredPath) {
        Path path = Path.of(configuredPath);
        return path.isAbsolute() ? path.normalize() : workspaceRoot.resolve(configuredPath).toAbsolutePath().normalize();
    }

    /**
     * Базовая сессия для tokenizer/DecisionService (03-02, 03-03) — только внутри пакета
     * {@code decision}, чтобы вендорные типы не протекали наружу.
     */
    OrtSession session() {
        return session;
    }

    /**
     * Среда ORT для tokenizer/DecisionService (03-02, 03-03) — только внутри пакета
     * {@code decision}.
     */
    OrtEnvironment environment() {
        return environment;
    }

    /**
     * Прогревает сессию: строит заглушки входов по объявленным формам и прогоняет
     * {@value #WARMUP_ITERATIONS} итераций. Возвращает измерения (load_ms, latency, память,
     * имена и формы входов/выходов).
     */
    public WarmUp warmUp() {
        long warmStart = System.nanoTime();

        Map<String, NodeInfo> inputInfo = inputInfo();
        Map<String, OnnxTensor> inputs = new LinkedHashMap<>();
        StringBuilder inputShapes = new StringBuilder();
        for (Map.Entry<String, NodeInfo> entry : inputInfo.entrySet()) {
            inputs.put(entry.getKey(), createDummyTensor(entry.getValue()));
            inputShapes.append(entry.getKey()).append('=').append(shapeString(entry.getValue())).append(' ');
        }

        long[] latencies = new long[WARMUP_ITERATIONS];
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            long start = System.nanoTime();
            try (OrtSession.Result ignored = run(inputs)) {
                // результат не нужен — важен прогон
            }
            latencies[i] = (System.nanoTime() - start) / 1_000_000;
        }
        inputs.values().forEach(OnnxTensor::close);

        long warmUpMs = (System.nanoTime() - warmStart) / 1_000_000;
        long[] sorted = latencies.clone();
        java.util.Arrays.sort(sorted);

        StringBuilder outputShapes = new StringBuilder();
        Map<String, NodeInfo> outputInfo = outputInfo();
        for (Map.Entry<String, NodeInfo> entry : outputInfo.entrySet()) {
            outputShapes.append(entry.getKey()).append('=').append(shapeString(entry.getValue())).append(' ');
        }

        long heapMb = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / (1024 * 1024);
        long committedMb = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                .getCommittedVirtualMemorySize() / (1024 * 1024);

        WarmUp stats = new WarmUp(
                loadMs, warmUpMs,
                sorted[0], sorted[sorted.length / 2], sorted[sorted.length - 1],
                heapMb, committedMb,
                new TreeSet<>(inputInfo.keySet()), new TreeSet<>(outputInfo.keySet()),
                inputShapes.toString().trim(), outputShapes.toString().trim());

        log.info("GLiNER2.5-Decide warm-up: iterations={}, latency_ms(min/p50/max)={}/{}/{}, "
                        + "heap_mb={}, committed_mb={}, load_ms={}, inputs={}, outputs={}, "
                        + "input_shapes={}, output_shapes={}",
                WARMUP_ITERATIONS, stats.latencyMinMs(), stats.latencyP50Ms(), stats.latencyMaxMs(),
                stats.heapMb(), stats.committedMb(), stats.loadMs(),
                stats.inputNames(), stats.outputNames(), stats.inputShapes(), stats.outputShapes());
        return stats;
    }

    /**
     * Запускает инференс на уже подготовленных входах (шаг 03-03, {@code core/DecisionService}).
     *
     * <p>Вендорные типы ORT остаются внутри обёртки (ENGINEERING §1: не протекают в публичные API):
     * метод принимает сырые {@code long[]}-массивы и возвращает сырые {@code float[]}-логиты выхода
     * {@code logits}. Порядок входов фиксирован моделью (03-01): {@code input_ids},
     * {@code attention_mask}, {@code marker_positions}; форма каждого — {@code (1, len)}.
     *
     * @param inputIds         id токенов без {@code [CLS]}/{@code [SEP]}
     * @param attentionMask    маска внимания (1 для значимых токенов)
     * @param markerPositions позиции токенов {@code [L]} в {@code inputIds}
     * @return логиты выхода {@code logits} формы {@code (1, markers)} в виде плоского массива
     */
    public float[] runInference(long[] inputIds, long[] attentionMask, long[] markerPositions) {
        if (inputIds.length != attentionMask.length) {
            throw new IllegalStateException("Несовпадение длин input_ids и attention_mask: "
                    + inputIds.length + " vs " + attentionMask.length);
        }
        if (markerPositions.length == 0) {
            throw new IllegalStateException("Пустой marker_positions — список меток не задан");
        }

        Map<String, OnnxTensor> inputs = new LinkedHashMap<>();
        try {
            inputs.put(INPUT_IDS, OnnxTensor.createTensor(environment,
                    LongBuffer.wrap(inputIds), new long[]{1, inputIds.length}));
            inputs.put(ATTENTION_MASK, OnnxTensor.createTensor(environment,
                    LongBuffer.wrap(attentionMask), new long[]{1, attentionMask.length}));
            inputs.put(MARKER_POSITIONS, OnnxTensor.createTensor(environment,
                    LongBuffer.wrap(markerPositions), new long[]{1, markerPositions.length}));

            try (OrtSession.Result result = session.run(inputs)) {
                OnnxValue value = result.get(LOGITS)
                        .orElseThrow(() -> new IllegalStateException(
                                "Выход '" + LOGITS + "' отсутствует среди выходов сессии"));
                if (!(value instanceof OnnxTensor logits)) {
                    throw new IllegalStateException("Выход модели не является тензором: "
                            + value.getClass().getSimpleName());
                }
                FloatBuffer buffer = logits.getFloatBuffer();
                float[] flat = new float[buffer.remaining()];
                buffer.get(flat);
                return flat;
            }
        } catch (OrtException e) {
            throw new IllegalStateException("Ошибка инференса GLiNER2.5-Decide", e);
        } finally {
            inputs.values().forEach(OnnxTensor::close);
        }
    }

    private Map<String, NodeInfo> inputInfo() {
        try {
            return session.getInputInfo();
        } catch (OrtException e) {
            throw new IllegalStateException("Не удалось получить входы GLiNER2.5-Decide", e);
        }
    }

    private Map<String, NodeInfo> outputInfo() {
        try {
            return session.getOutputInfo();
        } catch (OrtException e) {
            throw new IllegalStateException("Не удалось получить выходы GLiNER2.5-Decide", e);
        }
    }

    private OrtSession.Result run(Map<String, OnnxTensor> inputs) {
        try {
            return session.run(inputs);
        } catch (OrtException e) {
            throw new IllegalStateException("Ошибка инференса GLiNER2.5-Decide при warm-up", e);
        }
    }

    /**
     * Создаёт тензор-заглушку по объявленной форме входа: динамические измерения заменяются
     * на {@value #WARMUP_DYNAMIC_DIM}. Поддерживаются скалярные тензоры (тензоры последовательностей
     * и map как входы не используются в GLiNER2.5-Decide).
     */
    private OnnxTensor createDummyTensor(NodeInfo node) {
        ValueInfo valueInfo = node.getInfo();
        if (!(valueInfo instanceof TensorInfo tensor)) {
            throw new IllegalStateException("Вход модели не является тензором: " + node.getName()
                    + " (" + valueInfo.getClass().getSimpleName() + ")");
        }
        long[] declared = tensor.getShape();
        long[] shape = new long[declared.length];
        long numElements = 1;
        for (int i = 0; i < declared.length; i++) {
            long dim = declared[i] > 0 ? declared[i] : WARMUP_DYNAMIC_DIM;
            shape[i] = dim;
            numElements *= dim;
        }
        if (numElements <= 0) {
            numElements = 1;
            shape = new long[]{1};
        }
        int capacity = (int) numElements;
        try {
            return switch (tensor.type) {
                case FLOAT, FLOAT16, BFLOAT16 -> OnnxTensor.createTensor(environment, FloatBuffer.allocate(capacity), shape);
                case DOUBLE -> OnnxTensor.createTensor(environment, DoubleBuffer.allocate(capacity), shape);
                case INT8, UINT8 -> OnnxTensor.createTensor(environment, ByteBuffer.allocate(capacity), shape);
                case INT16 -> OnnxTensor.createTensor(environment, ShortBuffer.allocate(capacity), shape);
                case INT32 -> OnnxTensor.createTensor(environment, IntBuffer.allocate(capacity), shape);
                case INT64 -> OnnxTensor.createTensor(environment, LongBuffer.allocate(capacity), shape);
                default -> throw new IllegalStateException("Неподдерживаемый тип входа модели: "
                        + node.getName() + " (" + tensor.type + ")");
            };
        } catch (OrtException e) {
            throw new IllegalStateException("Не удалось создать вход-заглушку для " + node.getName(), e);
        }
    }

    private static String shapeString(NodeInfo node) {
        ValueInfo valueInfo = node.getInfo();
        if (valueInfo instanceof TensorInfo tensor) {
            return java.util.Arrays.toString(tensor.getShape());
        }
        return valueInfo.getClass().getSimpleName();
    }

    /**
     * Закрывает сессию. Среда ORT — JVM-wide singleton, намеренно не закрывается.
     */
    @Override
    public void close() {
        try {
            session.close();
        } catch (OrtException e) {
            log.warn("Не удалось закрыть сессию GLiNER2.5-Decide: {}", e.getMessage());
        }
    }

    /**
     * Результат прогрева модели (шаг 03-01, критерий завершения №2/№5).
     *
     * @param loadMs         время загрузки сессии, мс
     * @param warmUpMs       время прогрева, мс
     * @param latencyMinMs   минимальная задержка итерации, мс
     * @param latencyP50Ms   медианная задержка итерации, мс
     * @param latencyMaxMs   максимальная задержка итерации, мс
     * @param heapMb         занятая куча JVM после прогрева, МБ (прокси для RSS)
     * @param committedMb    коммитированная виртуальная память процесса, МБ
     * @param inputNames     имена входов {@code OrtSession}
     * @param outputNames    имена выходов {@code OrtSession}
     * @param inputShapes    формы входов
     * @param outputShapes   формы выходов
     */
    public record WarmUp(
            long loadMs,
            long warmUpMs,
            long latencyMinMs,
            long latencyP50Ms,
            long latencyMaxMs,
            long heapMb,
            long committedMb,
            Set<String> inputNames,
            Set<String> outputNames,
            String inputShapes,
            String outputShapes) {
    }
}
