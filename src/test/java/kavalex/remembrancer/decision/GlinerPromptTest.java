package kavalex.remembrancer.decision;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Юнит-тесты сборки промпта {@link GlinerPrompt} (шаг 03-03).
 *
 * <p>Фиксируют эталонный формат: маркер перед меткой, блоки через {@code [SEP_STRUCT]},
 * текст через {@code [SEP_TEXT]}, нормализация текста как в {@code gliner2/processor.py}.
 */
class GlinerPromptTest {

    private static final String TEAM = "team";
    private static final String URGENT = "urgent";

    @Test
    void build_matchesReferenceFormat() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(List.of(
                        new GlinerPrompt.Question(TEAM, List.of("payments", "account", "other")),
                        new GlinerPrompt.Question(URGENT, List.of("yes", "no"))),
                "My payouts have failed three times this week and nobody replied to my emails.");

        assertEquals("([P] team ([L] payments[L] account[L] other ) )"
                        + "[SEP_STRUCT] ([P] urgent ([L] yes[L] no ) )"
                        + "[SEP_TEXT] my payouts have failed three times this week and nobody replied to my emails .",
                prompt.prompt());
    }

    @Test
    void build_markerPrecedesEveryLabel() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(
                "pick the topic", List.of("payments", "account"), "text");

        assertTrue(prompt.prompt().contains("([L] payments[L] account ) )"),
                "маркер стоит перед меткой, без хвостового маркера: " + prompt.prompt());
        assertFalse(prompt.prompt().contains("payments [L]"),
                "маркер не должен стоять после метки через пробел");
        assertEquals(2, count(prompt.prompt(), GlinerPrompt.MARKER), "по одному маркеру на метку");
    }

    @Test
    void build_blocksAndTextSeparatedByReferenceTokens() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(List.of(
                        new GlinerPrompt.Question(TEAM, List.of("payments")),
                        new GlinerPrompt.Question(URGENT, List.of("yes"))),
                "text");

        assertEquals(1, count(prompt.prompt(), GlinerPrompt.SEP_STRUCT),
                "между двумя блоками ровно один [SEP_STRUCT]");
        assertEquals(1, count(prompt.prompt(), GlinerPrompt.SEP_TEXT));
        assertTrue(prompt.prompt().contains(")[SEP_STRUCT] ([P] "),
                "пробел после [SEP_STRUCT] и отсутствие пробела перед ним");
        assertTrue(prompt.prompt().contains(")[SEP_TEXT] text"));
        assertFalse(prompt.prompt().contains(GlinerPrompt.SEP_STRUCT + " " + GlinerPrompt.SEP_TEXT),
                "перед текстом нет лишнего [SEP_STRUCT]");
    }

    @Test
    void build_normalizesTextLikeReference() {
        assertEquals("hello world .", text("  Hello   WORLD  "));
        assertEquals("готово !", text("Готово!"));
        assertEquals("e-mail : test@example.com .", text("E-mail: Test@Example.com"));
        assertEquals(".", text(null));
        assertEquals(".", text("   "));
    }

    @Test
    void build_includesLabelDescriptionsInTask() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(List.of(new GlinerPrompt.Question(
                        "topic", List.of("hr", "it"), java.util.Map.of("hr", "Отпуска", "it", "Сбои"))),
                "text");

        assertTrue(prompt.prompt().contains(
                        "([P] topic [DESCRIPTION] hr: Отпуска [DESCRIPTION] it: Сбои ([L] hr[L] it ) )"),
                "описания меток идут в описании задачи по эталону: " + prompt.prompt());
    }

    @Test
    void build_keepsMultiWordLabelInsideSingleMarker() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(
                "pick the topic", List.of("billing team", "sales"), "text");

        assertTrue(prompt.prompt().contains("([L] billing team[L] sales ) )"),
                "многословная метка не разрывается: " + prompt.prompt());
        assertEquals(2, count(prompt.prompt(), GlinerPrompt.MARKER));
    }

    @Test
    void build_emptyLabelsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> GlinerPrompt.build("task", List.of(), "текст"));
    }

    @Test
    void build_emptyQuestionsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> GlinerPrompt.build(List.of(), "текст"));
    }

    @Test
    void question_labelsAreImmutable() {
        GlinerPrompt.Question question = new GlinerPrompt.Question("task",
                new java.util.ArrayList<>(List.of("метка")));
        assertThrows(UnsupportedOperationException.class, () -> question.labels().add("ещё"));
    }

    private static String text(String text) {
        String prompt = GlinerPrompt.build("task", List.of("label"), text).prompt();
        return prompt.substring(prompt.indexOf(GlinerPrompt.SEP_TEXT) + GlinerPrompt.SEP_TEXT.length() + 1);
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
}
