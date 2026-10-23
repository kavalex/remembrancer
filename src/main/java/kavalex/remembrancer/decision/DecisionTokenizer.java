package kavalex.remembrancer.decision;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * DeBERTa-v3 токенизатор для GLiNER2.5-Decide (шаг 03-02, D-GLINER-ONNX-SETUP, D-SPIKE-EXTERNAL-DEPS).
 *
 * <p>Обёртка над DJL {@link HuggingFaceTokenizer} ({@code ai.djl.huggingface:tokenizers}): скрывает
 * вендорные типы {@code ai.djl.huggingface.tokenizers.*} (ENGINEERING §1) и переводит строку в
 * {@code input_ids}/{@code attention_mask}/{@code token_type_ids} — форму входов
 * GLiNER2.5-Decide-ONNX (03-01).
 *
 * <p><b>Параметры — из {@code tokenizer.json}</b> (spike 00/08: {@code maxLength=512},
 * {@code truncation=LONGEST_FIRST}); в коде и config они намеренно не дублируются
 * (критерий завершения №5 шага 03-02). Паддинг для одиночного инференса не применяется:
 * {@code padding=LONGEST} на одном тексте не добавляет токенов (batching — за 03-03).
 *
 * <p><b>Fail-fast</b> (D-FAIL-FAST, FR-JEV-06): отсутствующий/повреждённый {@code tokenizer.json}
 * → {@link IllegalStateException} с путём и подсказкой по скачиванию.
 *
 * <p><b>Жизненный цикл:</b> DJL-токенизатор — финализирующий ресурс (AutoCloseable), закрывается при
 * остановке контекста (конвенция {@code OrtSession} из 03-01). Создание ленивое
 * ({@code @Lazy}-бин, см. {@code DecisionTokenizerConfig}) и запускается из
 * {@code DecisionTokenizerInitializer}, чтобы отсутствие файла не роняло контекст.
 */
@Slf4j
public final class DecisionTokenizer implements AutoCloseable {

    private static final String FILE_NAME = "tokenizer.json";
    private static final String MODEL_DIR_HINT = "models/decision";

    private final HuggingFaceTokenizer tokenizer;

    private DecisionTokenizer(HuggingFaceTokenizer tokenizer) {
        this.tokenizer = tokenizer;
    }

    /**
     * Открывает токенизатор из {@code tokenizer.json}. Fail-fast: файл обязан существовать и быть
     * обычным файлом, иначе — {@link IllegalStateException} с путём и подсказкой по скачиванию.
     *
     * @param tokenizerPath путь к {@code tokenizer.json} (поставка модели, 03-01)
     */
    public static DecisionTokenizer open(Path tokenizerPath) {
        Path path = tokenizerPath.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("Токенизатор DeBERTa-v3 не найден (" + FILE_NAME + "): " + path
                    + ". Скачайте onnx-community/GLiNER2.5-Decide-ONNX (Apache-2.0) и положите "
                    + FILE_NAME + " в <workspace>/" + MODEL_DIR_HINT
                    + "/ (см. README.md в этом каталоге)");
        }

        long start = System.nanoTime();
        HuggingFaceTokenizer loaded;
        try {
            loaded = HuggingFaceTokenizer.builder()
                    .optTokenizerPath(path)
                    .build();
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Не удалось загрузить токенизатор DeBERTa-v3 из " + path
                    + " (файл повреждён или несовместим с DJL HuggingFaceTokenizer)", e);
        }

        long loadMs = (System.nanoTime() - start) / 1_000_000;
        log.info("DeBERTa-v3 tokenizer загружен: path={}, tokenizer_load_ms={}, max_length={}, truncation={}",
                path, loadMs, loaded.getMaxLength(), loaded.getTruncation());
        return new DecisionTokenizer(loaded);
    }

    /**
     * Кодирует текст в тензоры входов GLiNER2.5-Decide. Длина обрезки и стратегия truncation
     * берутся из {@code tokenizer.json} (spike 00/08: 512 / LONGEST_FIRST).
     *
     * @param text исходный текст
     * @return кодировка: {@code input_ids}, {@code attention_mask}, {@code token_type_ids}
     */
    public Encoding encode(String text) {
        ai.djl.huggingface.tokenizers.Encoding encoding = tokenizer.encode(text);
        return new Encoding(encoding.getIds(), encoding.getAttentionMask(), encoding.getTypeIds());
    }

    /**
     * Возвращает id токена для маркера вида {@code [L]}, {@code [P]}, {@code [SEP_STRUCT]}.
     *
     * <p>Маркеры GLiNER — добавленные токены словаря (в {@code tokenizer.json} это id
     * диапазона 128000+), каждый занимает ровно один токен. Метод кодирует одиночный маркер
     * и требует, чтобы результатом был ровно {@code [CLS], <id>, [SEP]} — иначе маркер
     * распался бы на подтокены, и поиск его позиции в последовательности был бы ненадёжен.
     *
     * <p>Id берётся из самого словаря, а не зашивается константой: при смене выгрузки
     * модели нумерация добавленных токенов может измениться.
     *
     * @param marker текст маркера, например {@code "[L]"}
     * @return id маркера в словаре
     * @throws IllegalStateException если маркер не кодируется ровно одним токеном
     */
    public long markerTokenId(String marker) {
        Encoding encoding = encode(marker);
        long[] ids = encoding.inputIds();
        if (ids.length != 3) {
            throw new IllegalStateException("Маркер '" + marker + "' не является одиночным токеном: "
                    + "после кодирования получилось " + ids.length + " токена(ов). "
                    + "Позиции маркеров в последовательности тогда ненадёжны.");
        }
        return ids[1];
    }

    /**
     * Декодирует id обратно в текст (для отладки/тестов), пропуская special-токены: round-trip
     * совпадает с исходной строкой без мусора {@code [CLS]}/{@code [SEP]}.
     *
     * @param ids токенные id
     * @return восстановленный текст
     */
    public String decode(long[] ids) {
        return tokenizer.decode(ids, true);
    }

    /**
     * Закрывает нативный ресурс DJL (конвенция {@code OrtSession} из 03-01).
     */
    @Override
    public void close() {
        tokenizer.close();
    }

    /**
     * Кодировка текста в тензоры входов модели.
     *
     * @param inputIds      id токенов (начинается с {@code [CLS]}, заканчивается {@code [SEP]})
     * @param attentionMask маска внимания (1 — значимый токен)
     * @param tokenTypeIds  тип последовательности (для одиночного текста — все 0)
     */
    public record Encoding(long[] inputIds, long[] attentionMask, long[] tokenTypeIds) {
    }
}
