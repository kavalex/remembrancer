package kavalex.remembrancer.decision;

import kavalex.remembrancer.properties.RemembrancerProperties;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit-тесты шага 03-02: fail-fast при отсутствии/повреждении {@code tokenizer.json}, значения по
 * умолчанию секции {@code remembrancer.decision} и (если файл присутствует локально) поведение
 * DeBERTa-v3 токенизатора — round-trip, special-токены, обрезка по maxLength из {@code tokenizer.json}.
 *
 * <p>Тесты, требующие реального {@code tokenizer.json}, пропускаются ({@link Assumptions}), когда
 * поставка модели отсутствует (её нет в git и на диске) — честный изолированный тест.
 */
class DecisionTokenizerTest {

    /**
     * Путь к поставке токенизатора: по умолчанию — рабочий каталог теста, может быть переопределён
     * системным свойством {@code remembrancer.test.decision-tokenizer} (для локального прогона с
     * реальным файлом).
     */
    private static final String TOKENIZER_PROPERTY = "remembrancer.test.decision-tokenizer";

    private static Path tokenizerPath() {
        String override = System.getProperty(TOKENIZER_PROPERTY);
        return override == null
                ? DecisionModel.resolve(Path.of("build/step-0302-workspace"), "models/decision/tokenizer.json")
                : Path.of(override);
    }

    private static void requireTokenizer() {
        Assumptions.assumeTrue(Files.isRegularFile(tokenizerPath()),
                "tokenizer.json отсутствует (" + tokenizerPath() + ") — тест пропущен");
    }

    @Test
    void open_missingFile_throwsIllegalStateExceptionWithHint(@TempDir Path tempDir) {
        Path missing = tempDir.resolve("tokenizer.json");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> DecisionTokenizer.open(missing));

        String message = exception.getMessage();
        assertTrue(message.contains("tokenizer.json"),
                "сообщение должно называть файл: " + message);
        assertTrue(message.contains(missing.toAbsolutePath().normalize().toString()),
                "сообщение должно содержать путь: " + message);
        assertTrue(message.contains("models/decision"),
                "сообщение должно содержать подсказку по размещению: " + message);
    }

    @Test
    void open_directory_throwsIllegalStateException(@TempDir Path tempDir) {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> DecisionTokenizer.open(tempDir));

        assertTrue(exception.getMessage().contains("tokenizer.json"));
        assertTrue(exception.getMessage().contains(tempDir.toAbsolutePath().normalize().toString()));
    }

    @Test
    void open_corruptFile_throwsIllegalStateException(@TempDir Path tempDir) throws IOException {
        Path corrupt = tempDir.resolve("tokenizer.json");
        Files.writeString(corrupt, "this is not a valid tokenizer.json");

        assertThrows(IllegalStateException.class, () -> DecisionTokenizer.open(corrupt));
    }

    @Test
    void properties_tokenizerPathDefault() {
        RemembrancerProperties properties = new RemembrancerProperties();

        assertEquals("models/decision/tokenizer.json", properties.getDecision().getTokenizerPath());
    }

    @Test
    void encode_isStableAcrossRepeatedCalls() {
        requireTokenizer();
        try (DecisionTokenizer tokenizer = DecisionTokenizer.open(tokenizerPath())) {
            String text = "Stable BPE ids for the same input.";
            long[] first = tokenizer.encode(text).inputIds();
            long[] second = tokenizer.encode(text).inputIds();

            assertArrayEquals(first, second, "повторный encode той же строки должен давать те же id");
        }
    }

    @Test
    void encode_decode_roundTripWithoutSpecialTokens() {
        requireTokenizer();
        try (DecisionTokenizer tokenizer = DecisionTokenizer.open(tokenizerPath())) {
            String text = "Hello world, this is a round-trip test.";
            DecisionTokenizer.Encoding encoding = tokenizer.encode(text);

            assertEquals(text, tokenizer.decode(encoding.inputIds()),
                    "round-trip должен восстанавливать строку без special-token мусора");
        }
    }

    @Test
    void encode_wrapsWithClsSepAndMasksAttention() {
        requireTokenizer();
        try (DecisionTokenizer tokenizer = DecisionTokenizer.open(tokenizerPath())) {
            DecisionTokenizer.Encoding encoding = tokenizer.encode("Hello world");

            assertEquals(1L, encoding.inputIds()[0],
                    "первый токен — [CLS] (id 1 из tokenizer.json)");
            assertEquals(2L, encoding.inputIds()[encoding.inputIds().length - 1],
                    "последний токен — [SEP] (id 2 из tokenizer.json)");
            assertEquals(encoding.inputIds().length, encoding.attentionMask().length);
            for (long mask : encoding.attentionMask()) {
                assertEquals(1L, mask, "attention_mask должен маскировать все значимые токены");
            }
            for (long typeId : encoding.tokenTypeIds()) {
                assertEquals(0L, typeId, "для одиночного текста token_type_ids = 0");
            }
        }
    }

    @Test
    void encode_truncatesLongTextAtModelMaxLength() {
        requireTokenizer();
        try (DecisionTokenizer tokenizer = DecisionTokenizer.open(tokenizerPath())) {
            StringBuilder longText = new StringBuilder();
            for (int i = 0; i < 3000; i++) {
                longText.append("word").append(i).append(' ');
            }

            DecisionTokenizer.Encoding encoding = tokenizer.encode(longText.toString());

            assertEquals(512, encoding.inputIds().length,
                    "длина обрезается до maxLength из tokenizer.json (spike 00/08)");
        }
    }
}
