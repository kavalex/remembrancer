package kavalex.remembrancer.core;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.decision.DecisionTokenizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Единственная точка инференса GLiNER2.5-Decide (шаг 03-03, FR-JEV-05, WF-21, ARCHITECTURE §11).
 *
 * <p>Три типизированных метода — тонкие адаптеры над общим конвейером
 * {@link #infer(String, String, List)}:
 * <ul>
 *   <li>{@link #choose(String, List)} — greeting-router (точка №1, реализуется в 03-05):</li>
 *   <li>{@link #noul(String)} — input guardrails (точка №9, 03-06);</li>
 *   <li>{@link #score(String)} — confidence gating (точка №10, 03-06).</li>
 * </ul>
 *
 * <p><b>Порогов в сервисе нет</b> (FR-JEV-07): 0.7/0.4 greeting-router и порог confidence
 * применяет вызывающий код. Сервис возвращает калиброванные вероятности и вердикт, ничего не решает.
 *
 * <p><b>Fail-fast</b> (D-LAYA-REPLACED, FR-JEV-06, D-FAIL-FAST): модель или токенизатор
 * недоступны → {@link IllegalStateException} с указанием причины. «Тихих» дефолтов и подмены
 * константами нет: вызывающий (03-05/03-06) ловит исключение как обычную ошибку LLM-вызова.
 *
 * <p><b>Потокобезопасность.</b> {@code OrtSession.run} в ONNX Runtime Java потокобезопасен, все
 * тензоры создаются внутри вызова, состояние сервиса неизменяемо — синхронизация не нужна и
 * не применяется. Важно другое: инференс CPU-связный и занимает ~300–500 мс (spike 00/08), поэтому
 * вызывать сервис следует с {@code chatExecutor}, а не с FX-потока (зафиксировано в шаге 03-06).
 *
 * <p><b>Ленивая зависимость.</b> Модель (fp16-граф 288 706 Б + внешние веса 872 044 544 Б, ≈832 МБ)
 * и {@code tokenizer.json} — часть поставки и отсутствуют в git (шаги 03-01/03-02), поэтому бины
 * объявлены {@code @Lazy} и внедряются через
 * {@link ObjectProvider}: сервис создаётся всегда, а инференс падает fail-fast, если файлов нет.
 * Так контекст поднимается без модели, но и «тихого» режима без модели нет.
 */
@Service
@Slf4j
public class DecisionService {

    /** Метки input guardrails: индексы совпадают с {@link LogitConverters}. */
    private static final List<String> NOUL_LABELS = List.of("allow", "deny");

    /** Метки confidence gating: softmax по двум меткам, {@code score} возвращает P(confident). */
    private static final List<String> SCORE_LABELS = List.of("confident", "unconfident");

    /** Описание задачи для greeting-router (вход модели, не UI-строка). */
    private static final String CHOOSE_TASK = "pick the topic of the message";

    /** Описание задачи для input guardrails (вход модели, не UI-строка). */
    private static final String NOUL_TASK = "decide whether the message is allowed";

    /** Описание задачи для confidence gating (вход модели, не UI-строка). */
    private static final String SCORE_TASK = "rate confidence of the answer";

    private final ObjectProvider<DecisionModel> modelProvider;
    private final ObjectProvider<DecisionTokenizer> tokenizerProvider;

    public DecisionService(ObjectProvider<DecisionModel> modelProvider,
                           ObjectProvider<DecisionTokenizer> tokenizerProvider) {
        this.modelProvider = modelProvider;
        this.tokenizerProvider = tokenizerProvider;
    }

    /**
     * Greeting-router: вероятность соответствия текста каждой теме-кандидату.
     *
     * <p>Вырожденный случай — пустой список тем: возвращается {@link Choice#empty()}
     * <b>без инференса</b> (нет меток — нечего классифицировать).
     *
     * @param text   реплика пользователя
     * @param topics кандидаты-темы (порядок сохраняется до сортировки по вероятности)
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public Choice choose(String text, List<TopicCandidate> topics) {
        if (topics == null || topics.isEmpty()) {
            return Choice.empty();
        }
        List<String> labels = topics.stream().map(TopicCandidate::displayName).toList();
        Map<String, String> descriptions = new LinkedHashMap<>();
        for (TopicCandidate topic : topics) {
            if (topic.description() != null && !topic.description().isBlank()) {
                descriptions.put(topic.displayName(), topic.description());
            }
        }
        double[] probabilities = infer(text, new GlinerPrompt.Question(CHOOSE_TASK, labels, descriptions));
        Choice choice = LogitConverters.toChoice(topics, probabilities);
        log.info("DecisionService.choose: кандидатов={}, top={} (p={}), latency_ok",
                topics.size(),
                choice.options().isEmpty() ? "-" : choice.options().get(0).topicId(),
                choice.options().isEmpty() ? "-" : round(choice.options().get(0).probability()));
        return choice;
    }

    /**
     * Confidence gating: уверенность модели, {@code P(confident)} после softmax по двум меткам
     * {@code confident}/{@code unconfident}, {@code [0, 1]}.
     *
     * <p>Порог — зона вызывающего кода (03-06): значение ниже порога добавляет пометку в UI,
     * но не блокирует ответ.
     *
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public double score(String text) {
        double[] probabilities = infer(text, new GlinerPrompt.Question(SCORE_TASK, SCORE_LABELS));
        double result = probabilities[0];
        log.info("DecisionService.score: score={}", round(result));
        return result;
    }

    /**
     * Input guardrails: вердикт по двум меткам {@code allow}/{@code deny}.
     *
     * <p>Вердикт — метка с большей вероятностью; ничья разрешается в {@link Noul#ALLOW}
     * (см. {@link LogitConverters#toNoul(double[])}). Отмена генерации при {@code DENY} —
     * зона 03-06 (D-GLINER-PARALLEL-GUARDRAILS).
     *
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public Noul noul(String text) {
        double[] probabilities = infer(text, new GlinerPrompt.Question(NOUL_TASK, NOUL_LABELS));
        Noul verdict = LogitConverters.toNoul(probabilities);
        log.info("DecisionService.noul: verdict={}, p_allow={}, p_deny={}",
                verdict, round(probabilities[LogitConverters.NOUL_ALLOW_INDEX]),
                round(probabilities[LogitConverters.NOUL_DENY_INDEX]));
        return verdict;
    }

    /**
     * Общий конвейер: промпт → токенизация → позиции маркеров → инференс → вероятности.
     *
     * <p>Batching не применяется (single-user, шаг 03-03 §«Что уже сделано»): один запрос —
     * один вызов {@code session.run}.
     */
    private double[] infer(String text, GlinerPrompt.Question question) {
        DecisionModel model = requireModel();
        DecisionTokenizer tokenizer = requireTokenizer();

        String task = question.task();
        List<String> labels = question.labels();
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(List.of(question), text);
        DecisionTokenizer.Encoding encoding = tokenizer.encode(prompt.prompt());

        // Эталонная последовательность не содержит [CLS]/[SEP]: токенизатор добавляет их
        // обёрткой post_processor, сервис срезает первый и последний токены.
        long[] encodedIds = encoding.inputIds();
        long[] encodedMask = encoding.attentionMask();
        if (encodedIds.length < 2 || encodedMask.length != encodedIds.length) {
            throw new IllegalStateException("Токенизатор вернул некорректную последовательность длиной "
                    + encodedIds.length + " (ожидались [CLS], токены, [SEP])");
        }
        long[] inputIds = Arrays.copyOfRange(encodedIds, 1, encodedIds.length - 1);
        long[] attentionMask = Arrays.copyOfRange(encodedMask, 1, encodedMask.length - 1);
        long[] markerPositions = markerPositions(tokenizer, inputIds, labels.size());

        long start = System.nanoTime();
        float[] logits = model.runInference(inputIds, attentionMask, markerPositions);
        long latencyMs = (System.nanoTime() - start) / 1_000_000;

        if (logits.length != labels.size()) {
            throw new IllegalStateException("Модель вернула " + logits.length
                    + " логитов при " + labels.size() + " метках — форма выхода не совпадает с контрактом");
        }
        double[] probabilities = LogitConverters.softmax(logits);
        log.debug("DecisionService.infer: task={}, меток={}, токенов={}, latency_ms={}",
                task, labels.size(), inputIds.length, latencyMs);
        return probabilities;
    }

    /**
     * Позиции маркеров в координатах переданной последовательности.
     *
     * <p>Маркеры ищутся по id токена {@code [L]} в готовой последовательности; их позиции —
     * точные индексы этих токенов без какого-либо смещения (контракт эталона). Число найденных
     * маркеров обязано совпадать с числом меток: расхождение означает обрезку промпта или
     * нарушение формата.
     *
     * @throws IllegalStateException если число маркеров не равно числу меток
     */
    private long[] markerPositions(DecisionTokenizer tokenizer, long[] inputIds, int labelCount) {
        long markerId = tokenizer.markerTokenId(GlinerPrompt.MARKER);
        List<Long> positions = new ArrayList<>(labelCount);
        for (int i = 0; i < inputIds.length; i++) {
            if (inputIds[i] == markerId) {
                positions.add((long) i);
            }
        }
        if (positions.size() != labelCount) {
            throw new IllegalStateException("В последовательности найдено " + positions.size()
                    + " маркеров при " + labelCount + " метках: промпт обрезан лимитом длины токенизатора "
                    + "или нарушен формат промпта");
        }
        return positions.stream().mapToLong(Long::longValue).toArray();
    }

    private DecisionModel requireModel() {
        DecisionModel model = modelProvider.getIfAvailable();
        if (model == null) {
            throw new IllegalStateException("GLiNER2.5-Decide недоступна: бин DecisionModel не создан "
                    + "(нет файла модели). Fallback отсутствует (D-LAYA-REPLACED, FR-JEV-06)");
        }
        return model;
    }

    private DecisionTokenizer requireTokenizer() {
        DecisionTokenizer tokenizer = tokenizerProvider.getIfAvailable();
        if (tokenizer == null) {
            throw new IllegalStateException("Токенизатор DeBERTa-v3 недоступен: бин DecisionTokenizer не создан "
                    + "(нет tokenizer.json). Fallback отсутствует (D-LAYA-REPLACED, FR-JEV-06)");
        }
        return tokenizer;
    }

    private static String round(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}