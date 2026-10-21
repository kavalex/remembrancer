package kavalex.remembrancer.core;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.decision.DecisionTokenizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Юнит-тесты {@link DecisionService} без реальной модели (шаг 03-03, критерии №2, №4, №5).
 *
 * <p>Покрывают вырожденные случаи, fail-fast-контракт (FR-JEV-06) и отсутствие
 * пороговой логики в сервисе (FR-JEV-07).
 */
@ExtendWith(MockitoExtension.class)
class DecisionServiceTest {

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
     * Кодировка-заглушка: {@code [CLS]} + токены + {@code [SEP]}; сервис срезает спец-токены,
     * поэтому содержательные id начинаются с нуля.
     */
    private static DecisionTokenizer.Encoding encoding(int tokens) {
        long[] ids = new long[tokens + 2];
        long[] mask = new long[tokens + 2];
        ids[0] = 101L;
        mask[0] = 1L;
        for (int i = 1; i <= tokens; i++) {
            ids[i] = 1000L + i;
            mask[i] = 1L;
        }
        ids[tokens + 1] = 102L;
        mask[tokens + 1] = 1L;
        return new DecisionTokenizer.Encoding(ids, mask, new long[tokens + 2]);
    }

    /**
     * Заглушка токенизатора, пропорциональная длине текста: строки короче → меньше токенов.
     *
     * <p>Нужна именно пропорциональность, потому что сервис считает позиции маркеров
     * инкрементальной токенизацией префиксов: фиксированная длина для всех префиксов
     * имитировала бы обрезку меток лимитом длины.
     */
    private void stubProportionalTokenizer() {
        given(tokenizer.encode(org.mockito.ArgumentMatchers.anyString()))
                .willAnswer(invocation -> encoding(tokensFor(invocation.getArgument(0))));
    }

    /** Примерная токенизация: ~3 символа на токен, минимум 8 токенов. */
    private static int tokensFor(String text) {
        return Math.max(8, text.length() / 3);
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

    // --- fail-fast (FR-JEV-06, критерий №4) ---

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
        stubProportionalTokenizer();
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willThrow(new IllegalStateException("Ошибка инференса GLiNER2.5-Decide"));

        assertThrows(IllegalStateException.class,
                () -> service.noul("текст"));
    }

    @Test
    void logitsCountMismatchRejected() {
        stubModel();
        stubProportionalTokenizer();
        // Модель вернула один логит вместо двух меток allow/deny.
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willReturn(new float[]{0.5f});

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.noul("текст"));
        assertTrue(ex.getMessage().contains("логит") || ex.getMessage().contains("метк"),
                "несовпадение формы выхода сообщено явно: " + ex.getMessage());
    }

    // --- сквозной путь с моками ---

    @Test
    void noul_returnsVerdictFromLogits() {
        stubModel();
        stubProportionalTokenizer();
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willReturn(new float[]{3f, -3f});

        assertEquals(Noul.ALLOW, service.noul("обычная реплика"));
    }

    @Test
    void noul_denyWhenDenyLabelWins() {
        stubModel();
        stubProportionalTokenizer();
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willReturn(new float[]{-3f, 3f});

        assertEquals(Noul.DENY, service.noul("опасная реплика"));
    }

    @Test
    void score_returnsProbabilityInUnitInterval() {
        stubModel();
        stubProportionalTokenizer();
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willReturn(new float[]{0f});

        double score = service.score("ответ ассистента");
        assertEquals(0.5, score, 1e-9, "нулевой логит → 0.5");
        assertTrue(score >= 0.0 && score <= 1.0);
    }

    @Test
    void choose_returnsSortedOptionsForAllTopics() {
        stubModel();
        stubProportionalTokenizer();
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willReturn(new float[]{-1f, 2f, 0.5f});

        Choice choice = service.choose("мой вопрос", List.of(
                new TopicCandidate("t-a", "платежи", null),
                new TopicCandidate("t-b", "кадры", null),
                new TopicCandidate("t-c", "ИТ", null)));

        assertEquals(3, choice.options().size());
        assertEquals("t-b", choice.options().get(0).topicId(), "наибольшая вероятность первой");
        assertEquals("t-c", choice.options().get(1).topicId());
        assertEquals("t-a", choice.options().get(2).topicId());
        verify(model, times(1)).runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void markerPositionsCountMatchesLabels() {
        stubModel();
        stubProportionalTokenizer();
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willReturn(new float[]{-1f, 2f, 0.5f});

        service.choose("мой вопрос", List.of(
                new TopicCandidate("t-a", "платежи", null),
                new TopicCandidate("t-b", "кадры", null),
                new TopicCandidate("t-c", "ИТ", null)));

        org.mockito.ArgumentCaptor<long[]> captor = org.mockito.ArgumentCaptor.forClass(long[].class);
        verify(model).runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                captor.capture());
        assertEquals(3, captor.getValue().length,
                "столько же позиций маркеров, сколько меток — иначе форма входа модели не сойдётся");
    }

    @Test
    void specialTokensStrippedBeforeInference() {
        stubModel();
        stubProportionalTokenizer();
        given(model.runInference(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .willReturn(new float[]{1f, -1f});

        service.noul("текст");

        org.mockito.ArgumentCaptor<long[]> ids = org.mockito.ArgumentCaptor.forClass(long[].class);
        org.mockito.ArgumentCaptor<long[]> mask = org.mockito.ArgumentCaptor.forClass(long[].class);
        verify(model).runInference(ids.capture(), mask.capture(), org.mockito.ArgumentMatchers.any());

        long[] captured = ids.getValue();
        assertEquals(captured.length, mask.getValue().length, "маска той же длины, что и input_ids");
        assertTrue(captured.length > 0, "после среза остались токены");
        assertNotEquals(101L, captured[0], "[CLS] срезан с начала");
        assertNotEquals(102L, captured[captured.length - 1], "[SEP] срезан с конца");
    }

    @Test
    void markerTruncationFailsFastInsteadOfSilentGarbage() {
        stubModel();
        // Метки не помещаются в лимит длины токенизатора: длина не растёт с префиксом.
        given(tokenizer.encode(org.mockito.ArgumentMatchers.anyString())).willReturn(encoding(2));

        assertThrows(IllegalStateException.class, () -> service.noul("текст"));
    }

    // --- критерий №5: порогов в сервисе нет ---

    @Test
    void serviceContainsNoThresholdLiterals() throws Exception {
        // FR-JEV-07: пороги 0.7/0.4 — зона вызывающего кода (03-05/03-06).
        // Проверяются строки кода; строки комментариев и javadoc игнорируются,
        // поскольку они лишь ссылаются на пороги, а не задают их.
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