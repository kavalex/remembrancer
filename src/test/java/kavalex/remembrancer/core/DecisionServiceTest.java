package kavalex.remembrancer.core;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.decision.DecisionTokenizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Юнит-тесты {@link DecisionService} без реальной модели (шаг 03-03).
 *
 * <p>Покрывают вырожденные случаи, fail-fast-контракт (FR-JEV-06), точные позиции маркеров
 * и отсутствие пороговой логики в сервисе (FR-JEV-07).
 */
@ExtendWith(MockitoExtension.class)
class DecisionServiceTest {

    private static final long CLS = 101L;
    private static final long SEP = 102L;
    private static final long MARKER_ID = 128007L;

    @Mock
    private ObjectProvider<DecisionModel> modelProvider;

    @Mock
    private ObjectProvider<DecisionTokenizer> tokenizerProvider;

    @Mock
    private DecisionModel model;

    @Mock
    private DecisionTokenizer tokenizer;

    private DecisionService service;

    @BeforeEach
    void setUp() {
        service = new DecisionService(modelProvider, tokenizerProvider);
    }

    private void stubModel() {
        given(modelProvider.getIfAvailable()).willReturn(model);
        given(tokenizerProvider.getIfAvailable()).willReturn(tokenizer);
    }

    /**
     * Заглушка токенизатора: {@code [CLS] + ([L], слово)* + [SEP]}, число маркеров берётся
     * из промпта. После среза спец-токенов маркеры стоят на чётных индексах.
     */
    private void stubTokenizer() {
        given(tokenizer.markerTokenId(GlinerPrompt.MARKER)).willReturn(MARKER_ID);
        given(tokenizer.encode(anyString())).willAnswer(invocation ->
                encodingWithMarkers(count(invocation.getArgument(0), GlinerPrompt.MARKER)));
    }

    private static DecisionTokenizer.Encoding encodingWithMarkers(int markers) {
        long[] ids = new long[markers * 2 + 2];
        long[] mask = new long[ids.length];
        ids[0] = CLS;
        mask[0] = 1L;
        int index = 1;
        for (int i = 0; i < markers; i++) {
            ids[index] = MARKER_ID;
            mask[index] = 1L;
            index++;
            ids[index] = 1000L + i;
            mask[index] = 1L;
            index++;
        }
        ids[index] = SEP;
        mask[index] = 1L;
        return new DecisionTokenizer.Encoding(ids, mask, new long[ids.length]);
    }

    private static int count(String text, String token) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(token, index)) >= 0) {
            count++;
            index += token.length();
        }
        return count;
    }

    // --- вырожденные случаи ---

    @Test
    void choose_emptyTopicsReturnsEmptyWithoutInference() {
        Choice choice = service.choose("любой текст", List.of());

        assertTrue(choice.options().isEmpty());
        verify(modelProvider, never()).getIfAvailable();
        verify(tokenizerProvider, never()).getIfAvailable();
    }

    @Test
    void choose_nullTopicsReturnsEmptyWithoutInference() {
        assertTrue(service.choose("любой текст", null).options().isEmpty());
        verify(modelProvider, never()).getIfAvailable();
    }

    // --- fail-fast (FR-JEV-06) ---

    @Test
    void choose_modelUnavailableFailsFast() {
        given(modelProvider.getIfAvailable()).willReturn(null);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.choose("текст", List.of(new TopicCandidate("t-1", "тема", null))));

        assertTrue(ex.getMessage().contains("GLiNER2.5-Decide"), "в сообщении назван источник сбоя: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("Fallback"), "отсутствие fallback проговорено явно");
    }

    @Test
    void noul_modelUnavailableFailsFast() {
        given(modelProvider.getIfAvailable()).willReturn(null);

        assertThrows(IllegalStateException.class, () -> service.noul("текст"));
    }

    @Test
    void score_modelUnavailableFailsFast() {
        given(modelProvider.getIfAvailable()).willReturn(null);

        assertThrows(IllegalStateException.class, () -> service.score("текст"));
    }

    @Test
    void noul_tokenizerUnavailableFailsFast() {
        given(modelProvider.getIfAvailable()).willReturn(model);
        given(tokenizerProvider.getIfAvailable()).willReturn(null);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.noul("текст"));

        assertTrue(ex.getMessage().contains("токенизатор") || ex.getMessage().contains("Токенизатор"),
                "в сообщении назван источник сбоя: " + ex.getMessage());
    }

    @Test
    void inferenceExceptionPropagatesWithoutSilentDefault() {
        stubModel();
        stubTokenizer();
        given(model.runInference(any(), any(), any()))
                .willThrow(new IllegalStateException("Ошибка инференса GLiNER2.5-Decide"));

        assertThrows(IllegalStateException.class, () -> service.noul("текст"));
    }

    @Test
    void logitsCountMismatchRejected() {
        stubModel();
        stubTokenizer();
        // Модель вернула один логит вместо двух меток allow/deny.
        given(model.runInference(any(), any(), any())).willReturn(new float[]{0.5f});

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.noul("текст"));
        assertTrue(ex.getMessage().contains("логит") || ex.getMessage().contains("метк"),
                "несовпадение формы выхода сообщено явно: " + ex.getMessage());
    }

    // --- сквозной путь с моками ---

    @Test
    void noul_returnsVerdictFromLogits() {
        stubModel();
        stubTokenizer();
        given(model.runInference(any(), any(), any())).willReturn(new float[]{3f, -3f});

        assertEquals(Noul.ALLOW, service.noul("обычная реплика"));
    }

    @Test
    void noul_denyWhenDenyLabelWins() {
        stubModel();
        stubTokenizer();
        given(model.runInference(any(), any(), any())).willReturn(new float[]{-3f, 3f});

        assertEquals(Noul.DENY, service.noul("опасная реплика"));
    }

    @Test
    void score_returnsConfidentProbabilityFromTwoLabels() {
        stubModel();
        stubTokenizer();
        given(model.runInference(any(), any(), any())).willReturn(new float[]{0f, 0f});

        double score = service.score("ответ ассистента");
        assertEquals(0.5, score, 1e-9, "равные логиты confident/unconfident → 0.5");
        assertTrue(score >= 0.0 && score <= 1.0);
    }

    @Test
    void choose_returnsSortedOptionsForAllTopics() {
        stubModel();
        stubTokenizer();
        given(model.runInference(any(), any(), any())).willReturn(new float[]{-1f, 2f, 0.5f});

        Choice choice = service.choose("мой вопрос", List.of(
                new TopicCandidate("t-a", "платежи", null),
                new TopicCandidate("t-b", "кадры", null),
                new TopicCandidate("t-c", "ИТ", null)));

        assertEquals(3, choice.options().size());
        assertEquals("t-b", choice.options().get(0).topicId(), "наибольшая вероятность первой");
        assertEquals("t-c", choice.options().get(1).topicId());
        assertEquals("t-a", choice.options().get(2).topicId());
        verify(model, times(1)).runInference(any(), any(), any());
    }

    @Test
    void markerPositionsAreExactTokenIndices() {
        stubModel();
        stubTokenizer();
        given(model.runInference(any(), any(), any())).willReturn(new float[]{-1f, 2f, 0.5f});

        service.choose("мой вопрос", List.of(
                new TopicCandidate("t-a", "платежи", null),
                new TopicCandidate("t-b", "кадры", null),
                new TopicCandidate("t-c", "ИТ", null)));

        ArgumentCaptor<long[]> captor = ArgumentCaptor.forClass(long[].class);
        verify(model).runInference(any(), any(), captor.capture());
        assertArrayEquals(new long[]{0L, 2L, 4L}, captor.getValue(),
                "позиции маркеров — точные индексы [L] в срезанной последовательности, без смещения");
    }

    @Test
    void specialTokensStrippedBeforeInference() {
        stubModel();
        stubTokenizer();
        given(model.runInference(any(), any(), any())).willReturn(new float[]{1f, -1f});

        service.noul("текст");

        ArgumentCaptor<long[]> ids = ArgumentCaptor.forClass(long[].class);
        ArgumentCaptor<long[]> mask = ArgumentCaptor.forClass(long[].class);
        verify(model).runInference(ids.capture(), mask.capture(), any());

        long[] captured = ids.getValue();
        assertEquals(captured.length, mask.getValue().length, "маска той же длины, что и input_ids");
        assertEquals(MARKER_ID, captured[0], "[CLS] срезан: первым идёт маркер");
        assertTrue(captured[captured.length - 1] != SEP, "[SEP] срезан с конца");
    }

    @Test
    void markerCountMismatchFailsFastInsteadOfSilentGarbage() {
        stubModel();
        given(tokenizer.markerTokenId(GlinerPrompt.MARKER)).willReturn(MARKER_ID);
        // На две метки allow/deny пришёл только один маркер — промпт обрезан.
        given(tokenizer.encode(anyString())).willReturn(encodingWithMarkers(1));

        assertThrows(IllegalStateException.class, () -> service.noul("текст"));
    }

    // --- FR-JEV-07: порогов в сервисе нет ---

    @Test
    void serviceContainsNoThresholdLiterals() throws Exception {
        String source = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(
                "src/main/java/kavalex/remembrancer/core/DecisionService.java")),
                java.nio.charset.StandardCharsets.UTF_8);

        for (String line : source.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                continue;
            }
            assertTrue(!trimmed.contains("0.7"), "в коде сервиса нет порога 0.7: " + trimmed);
            assertTrue(!trimmed.contains("0.4"), "в коде сервиса нет порога 0.4: " + trimmed);
        }
    }
}
