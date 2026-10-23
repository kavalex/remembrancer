package kavalex.remembrancer.decision;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kavalex.remembrancer.core.GlinerPrompt;
import kavalex.remembrancer.core.LogitConverters;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Golden-тест контракта GLiNER2.5-Decide: формат промпта, {@code input_ids},
 * {@code marker_positions} и вероятности сверяются с эталоном
 * {@code conversion/reference.json} репозитория модели.
 *
 * <p>Токенный тест работает без модели (нужен только {@code tokenizer.json}); тест вероятностей
 * требует модель и включается гейтом {@code -Dremembrancer.require-decision-model=true}.
 */
class DecisionPromptGoldenTest {

    private static final String EXPECTED_PROMPT = "([P] team ([L] payments[L] account[L] other ) )"
            + "[SEP_STRUCT] ([P] urgent ([L] yes[L] no ) )"
            + "[SEP_TEXT] my payouts have failed three times this week and nobody replied to my emails .";

    private static final double TOLERANCE = 1e-3;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void promptAndTokensMatchReference() throws Exception {
        Path tokenizerPath = tokenizerPath();
        Assumptions.assumeTrue(Files.isRegularFile(tokenizerPath),
                "tokenizer.json недоступен: " + tokenizerPath.toAbsolutePath());

        JsonNode reference = reference();
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(questions(reference), reference.get("text").asText());
        assertEquals(EXPECTED_PROMPT, prompt.prompt());

        try (DecisionTokenizer tokenizer = DecisionTokenizer.open(tokenizerPath)) {
            DecisionTokenizer.Encoding encoding = tokenizer.encode(prompt.prompt());
            long[] inputIds = withoutSpecialTokens(encoding.inputIds());
            assertArrayEquals(longs(reference.get("input_ids")), inputIds,
                    "input_ids не совпадают с эталоном");

            long markerId = tokenizer.markerTokenId(GlinerPrompt.MARKER);
            long[] expectedPositions = positions(reference.get("marker_positions"));
            assertArrayEquals(expectedPositions, positions(inputIds, markerId),
                    "marker_positions не совпадают с эталоном");
        }
    }

    @Test
    void probabilitiesMatchReference() throws Exception {
        Path tokenizerPath = tokenizerPath();
        Path modelPath = workspace().resolve("models/decision/model_fp16.onnx");
        Path modelDataPath = workspace().resolve("models/decision/model_fp16.onnx_data");
        boolean required = Boolean.parseBoolean(System.getProperty("remembrancer.require-decision-model", "false"));

        boolean available = Files.isRegularFile(tokenizerPath)
                && Files.isRegularFile(modelPath)
                && Files.isRegularFile(modelDataPath);
        if (!available && required) {
            fail("Модель обязательна (-Dremembrancer.require-decision-model=true), но файлы не найдены: "
                    + modelPath.toAbsolutePath());
        }
        Assumptions.assumeTrue(available, "Модель/токенизатор недоступны: " + modelPath.toAbsolutePath());

        JsonNode reference = reference();
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(questions(reference), reference.get("text").asText());

        try (DecisionTokenizer tokenizer = DecisionTokenizer.open(tokenizerPath);
             DecisionModel model = DecisionModel.open(modelPath, 1)) {
            DecisionTokenizer.Encoding encoding = tokenizer.encode(prompt.prompt());
            long[] inputIds = withoutSpecialTokens(encoding.inputIds());
            long[] attentionMask = withoutSpecialTokens(encoding.attentionMask());
            long markerId = tokenizer.markerTokenId(GlinerPrompt.MARKER);
            long[] markerPositions = positions(inputIds, markerId);

            float[] logits = model.runInference(inputIds, attentionMask, markerPositions);
            assertEquals(5, logits.length, "ожидался один логит на каждый маркер");

            JsonNode expectedGroups = reference.get("probabilities");
            int offset = 0;
            for (JsonNode expectedGroup : expectedGroups) {
                int size = expectedGroup.size();
                double[] actual = LogitConverters.softmax(Arrays.copyOfRange(logits, offset, offset + size));
                assertArrayEquals(doubles(expectedGroup), actual, TOLERANCE,
                        "вероятности вопроса не совпадают с эталоном");
                assertEquals(1.0, Arrays.stream(actual).sum(), 1e-9, "сумма вероятностей вопроса должна быть 1");
                offset += size;
            }
            assertEquals(logits.length, offset, "число логитов не совпало с числом меток эталона");
        }
    }

    private JsonNode reference() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/decision/reference-example.json")) {
            assertNotNull(stream, "ресурс decision/reference-example.json не найден");
            return objectMapper.readTree(stream);
        }
    }

    private static List<GlinerPrompt.Question> questions(JsonNode reference) {
        List<GlinerPrompt.Question> questions = new ArrayList<>();
        for (JsonNode question : reference.get("questions")) {
            questions.add(new GlinerPrompt.Question(question.get(0).asText(), strings(question.get(1))));
        }
        return questions;
    }

    private static long[] withoutSpecialTokens(long[] ids) {
        assertTrue(ids.length >= 2, "токенизатор должен вернуть [CLS], токены, [SEP]");
        return Arrays.copyOfRange(ids, 1, ids.length - 1);
    }

    private static long[] positions(long[] inputIds, long markerId) {
        List<Long> positions = new ArrayList<>();
        for (int i = 0; i < inputIds.length; i++) {
            if (inputIds[i] == markerId) {
                positions.add((long) i);
            }
        }
        return positions.stream().mapToLong(Long::longValue).toArray();
    }

    private static Path workspace() {
        return Path.of(System.getProperty("remembrancer.test.decision-workspace", "build/step-0303-workspace"));
    }

    private static Path tokenizerPath() {
        String configured = System.getProperty("remembrancer.test.decision-tokenizer");
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured);
        }
        Path workspacePath = workspace().resolve("models/decision/tokenizer.json");
        if (Files.isRegularFile(workspacePath)) {
            return workspacePath;
        }
        return Path.of("build/step-0302-workspace/models/decision/tokenizer.json");
    }

    private static long[] longs(JsonNode node) {
        long[] values = new long[node.size()];
        for (int i = 0; i < node.size(); i++) {
            values[i] = node.get(i).asLong();
        }
        return values;
    }

    private static long[] positions(JsonNode node) {
        return longs(node);
    }

    private static double[] doubles(JsonNode node) {
        double[] values = new double[node.size()];
        for (int i = 0; i < node.size(); i++) {
            values[i] = node.get(i).asDouble();
        }
        return values;
    }

    private static List<String> strings(JsonNode node) {
        List<String> values = new ArrayList<>();
        for (JsonNode value : node) {
            values.add(value.asText());
        }
        return values;
    }
}
