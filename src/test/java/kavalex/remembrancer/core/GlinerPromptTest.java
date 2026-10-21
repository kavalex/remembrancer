package kavalex.remembrancer.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Юнит-тесты сборки промпта {@link GlinerPrompt} (шаг 03-03).
 *
 * <p>Проверяют форму, соответствующую контракту входов GLiNER2.5-Decide
 * ({@code marker_positions} — по одному на метку), и отказ на вырожденных данных.
 */
class GlinerPromptTest {

    @Test
    void build_containsEveryMarkerAndSeparator() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(
                "pick the topic", List.of("платежи", "кадры"), "мой вопрос");

        assertTrue(prompt.prompt().contains(GlinerPrompt.MARKER), "маркер метки присутствует");
        assertTrue(prompt.prompt().contains(GlinerPrompt.SEP_STRUCT), "разделитель структур присутствует");
        assertTrue(prompt.prompt().contains(GlinerPrompt.SEP_TEXT), "разделитель текста присутствует");
        assertTrue(prompt.prompt().contains("платежи"), "метка попала в промпт");
        assertTrue(prompt.prompt().endsWith("мой вопрос"), "текст — в конце промпта");
    }

    @Test
    void build_oneMarkerPerLabel() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(
                "pick the topic", List.of("платежи", "кадры", "ИТ"), "вопрос");

        assertEquals(3, prompt.markerEnds().size(),
                "по одной позиции маркера на метку — столько же чисел в marker_positions, сколько логитов");
    }

    @Test
    void build_markersOccurInLabelOrder() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build(
                "pick the topic", List.of("первая", "вторая"), "текст");

        List<Integer> ends = prompt.markerEnds();
        assertTrue(ends.get(0) < ends.get(1), "позиции маркеров возрастают в порядке меток");
        assertEquals(GlinerPrompt.MARKER,
                prompt.prompt().substring(ends.get(0) - GlinerPrompt.MARKER.length(), ends.get(0)),
                "каждая позиция указывает на конец маркера");
    }

    @Test
    void build_nullTextTreatedAsEmpty() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build("task", List.of("метка"), null);
        assertTrue(prompt.prompt().endsWith(" "), "null-текст даёт пустой хвост, а не падение");
    }

    @Test
    void build_emptyLabelsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> GlinerPrompt.build("task", List.of(), "текст"));
    }

    @Test
    void prompt_markerEndsImmutable() {
        GlinerPrompt.Prompt prompt = GlinerPrompt.build("task", List.of("метка"), "текст");
        List<Integer> ends = prompt.markerEnds();
        assertThrows(UnsupportedOperationException.class, () -> ends.add(42));
    }
}