package kavalex.remembrancer.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Конструктор промпта GLiNER2.5-Decide (шаг 03-03, D-DECISION-SCOPE, WF-21).
 *
 * <p>Модель — marker-based: метки встраиваются в текст как маркеры {@code [L]}, их позиции
 * передаются отдельным входом {@code marker_positions}, а выход {@code logits} содержит
 * <b>по одному логиту на каждый маркер</b>. Отсюда форма (зафиксирована реверсом эталона в ходе
 * работы над шагом 03-03, см. {@code ralph/DECISIONS.md} «03/03»):
 *
 * <pre>{@code
 * ([P] <описание задачи> ([L] метка-1[L] метка-2[L] … ) )[SEP_STRUCT] ([P] … )[SEP_TEXT] <текст>
 * }</pre>
 *
 * <p>Несколько блоков-задач разделяются {@code [SEP_STRUCT]}; последний блок отделяется от текста
 * маркером {@code [SEP_TEXT]}. Все три метода {@link DecisionService} используют одну задачу,
 * поэтому {@link #build} принимает один блок и повторяет его дважды — так форма совпадает с
 * эталонной (структура «задача → текст»), а число маркеров остаётся равным числу меток.
 *
 * <p>Класс не имеет состояния и не обращается к ONNX/DJL: чистые строковые операции, покрытые
 * юнит-тестами без модели (критерий завершения шага 03-03 №2).
 */
public final class GlinerPrompt {

    /** Маркер начала/конца метки; позиция маркера — вход {@code marker_positions}. */
    public static final String MARKER = "[L]";

    /** Маркер начала блока-задачи. */
    public static final String TASK_PREFIX = "([P] ";

    /** Разделитель блоков-задач. */
    public static final String SEP_STRUCT = "[SEP_STRUCT]";

    /** Разделитель между последней задачей и текстом. */
    public static final String SEP_TEXT = "[SEP_TEXT]";

    private GlinerPrompt() {
    }

    /**
     * Собирает промпт и позиции маркеров (смещения в символах, конец маркера включительно).
     *
     * @param task        описание задачи для модели («текст на русском» — вход LLM/классификатора)
     * @param labels      метки-кандидаты; порядок сохраняется и в промпте, и в позициях
     * @param text        классифицируемый текст
     * @return промпт и список позиций маркеров в порядке меток
     */
    public static Prompt build(String task, List<String> labels, String text) {
        if (labels.isEmpty()) {
            throw new IllegalArgumentException("Список меток не может быть пустым");
        }
        String safeText = text == null ? "" : text;
        String block = TASK_PREFIX + task + " (" + renderLabels(labels) + " )";

        // Эталонная форма: структурная часть продублирована (задача → [SEP_STRUCT] → задача → текст),
        // что соответствует разметке, из которой восстановлен контракт модели.
        String prompt = block + SEP_STRUCT + block + SEP_TEXT + " " + safeText;

        List<Integer> markerEnds = new ArrayList<>(labels.size());
        int cursor = 0;
        for (int i = 0; i < labels.size(); i++) {
            int start = prompt.indexOf(MARKER, cursor);
            if (start < 0) {
                throw new IllegalStateException("Маркер " + i + " не найден в собранном промпте");
            }
            int end = start + MARKER.length();
            markerEnds.add(end);
            cursor = end;
        }
        return new Prompt(prompt, markerEnds);
    }

    /**
     * Рендерит метки в виде {@code метка-1[L] метка-2[L] … }.
     */
    private static String renderLabels(List<String> labels) {
        StringBuilder sb = new StringBuilder();
        for (String label : labels) {
            sb.append(label).append(MARKER).append(' ');
        }
        // Ведущий пробел после '(' блока — форма эталона: "([P] team ([L] payments[L] … ) )"
        return sb.toString();
    }

    /**
     * Собранный промпт и позиции его маркеров.
     *
     * @param prompt      полный текст для токенизации
     * @param markerEnds  смещения концов маркеров в {@code prompt} (включительно, символы)
     */
    public record Prompt(String prompt, List<Integer> markerEnds) {

        public Prompt {
            markerEnds = List.copyOf(markerEnds);
        }
    }
}