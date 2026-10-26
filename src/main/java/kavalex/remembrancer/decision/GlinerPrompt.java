package kavalex.remembrancer.decision;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Конструктор промпта GLiNER2.5-Decide (шаг 03-03, D-DECISION-SCOPE, WF-21).
 *
 * <p>Форма промпта соответствует эталонной реализации
 * ({@code conversion/reference.json} репозитория модели и {@code gliner2/processor.py}):
 *
 * <pre>{@code
 * ([P] <задача> ([L] метка-1[L] метка-2 ) )[SEP_STRUCT] ([P] <задача> … )[SEP_TEXT] <текст>
 * }</pre>
 *
 * <p>Маркер {@code [L]} стоит <b>перед</b> меткой; блоки-задачи разделяются
 * {@code [SEP_STRUCT]}, последний блок отделяется от текста {@code [SEP_TEXT]}. Текст
 * нормализуется так же, как в эталоне: приводится к нижнему регистру, разбивается на слова и
 * знаки пунктуации, при отсутствии завершающей пунктуации добавляется точка.
 *
 * <p>Модель marker-based: выход {@code logits} содержит по одному логиту на каждый маркер, а
 * позиции маркеров передаются отдельным входом {@code marker_positions}. Токенизатор добавляет
 * {@code [CLS]}/{@code [SEP]}; сервис срезает их перед инференсом.
 *
 * <p>Класс не имеет состояния и не обращается к ONNX/DJL: чистые строковые операции, покрытые
 * юнит-тестами без модели.
 */
public final class GlinerPrompt {

    /** Маркер метки; его позиция — вход {@code marker_positions}. */
    public static final String MARKER = "[L]";

    /** Начало блока-задачи. */
    public static final String TASK_PREFIX = "([P] ";

    /** Разделитель блоков-задач. */
    public static final String SEP_STRUCT = "[SEP_STRUCT]";

    /** Разделитель между последней задачей и текстом. */
    public static final String SEP_TEXT = "[SEP_TEXT]";

    /**
     * Разбиение текста на слова и пунктуацию (семантика {@code WhitespaceTokenSplitter}):
     * URL, e-mail, @-упоминание, слово (с дефисами/подчёркиваниями) либо одиночный символ.
     */
    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "https?://\\S+|www\\.\\S+"
                    + "|[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}"
                    + "|@[a-z0-9_]+"
                    + "|[\\p{L}\\p{M}\\p{N}_\\u200c\\u200d]+(?:[-_][\\p{L}\\p{M}\\p{N}_\\u200c\\u200d]+)*"
                    + "|\\S",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private GlinerPrompt() {
    }

    /**
     * Собирает промпт для набора вопросов (задач) по эталонному формату.
     *
     * @param questions вопросы в порядке передачи; порядок меток сохраняется
     * @param text      классифицируемый текст
     * @throws IllegalArgumentException если список вопросов пуст
     */
    public static Prompt build(List<Question> questions, String text) {
        if (questions == null || questions.isEmpty()) {
            throw new IllegalArgumentException("Список вопросов не может быть пустым");
        }
        StringBuilder prompt = new StringBuilder();
        for (int i = 0; i < questions.size(); i++) {
            Question question = questions.get(i);
            if (question == null) {
                throw new IllegalArgumentException("Вопрос не может быть null");
            }
            if (i > 0) {
                prompt.append(SEP_STRUCT).append(' ');
            }
            prompt.append(renderBlock(question));
        }
        prompt.append(SEP_TEXT).append(' ').append(normalizeText(text));
        return new Prompt(prompt.toString());
    }

    /**
     * Собирает промпт для одного вопроса.
     */
    public static Prompt build(String task, List<String> labels, String text) {
        return build(List.of(new Question(task, labels)), text);
    }

    /**
     * Рендерит блок вопроса: {@code ([P] задача ([L] метка-1[L] метка-2 ) )}.
     *
     * <p>Описания меток (если заданы) добавляются к описанию задачи в эталонном виде
     * {@code [DESCRIPTION] метка: описание} — так же, как в {@code gliner2/processor.py}.
     */
    private static String renderBlock(Question question) {
        StringBuilder task = new StringBuilder(question.task());
        for (String label : question.labels()) {
            String description = question.descriptions().get(label);
            if (description != null && !description.isBlank()) {
                task.append(" [DESCRIPTION] ").append(label).append(": ").append(description);
            }
        }
        StringBuilder block = new StringBuilder(TASK_PREFIX)
                .append(task)
                .append(" (");
        for (String label : question.labels()) {
            block.append(MARKER).append(' ').append(label);
        }
        return block.append(" ) )").toString();
    }

    /**
     * Нормализует текст по эталону: trim, схлопывание пробелов, завершающая точка, разбиение
     * на слова/пунктуацию и приведение к нижнему регистру.
     */
    static String normalizeText(String text) {
        if (text == null) {
            return ".";
        }
        String normalized = text.strip();
        if (normalized.isEmpty()) {
            return ".";
        }
        normalized = normalized.replaceAll("\\s+", " ");
        char last = normalized.charAt(normalized.length() - 1);
        if (last != '.' && last != '!' && last != '?') {
            normalized = normalized + ".";
        }
        return String.join(" ", splitText(normalized));
    }

    /**
     * Разбивает нормализованный текст на токены в нижнем регистре.
     */
    static List<String> splitText(String text) {
        Matcher matcher = TOKEN_PATTERN.matcher(text);
        List<String> tokens = new ArrayList<>();
        while (matcher.find()) {
            tokens.add(matcher.group().toLowerCase(Locale.ROOT));
        }
        return tokens;
    }

    /**
     * Собранный промпт.
     *
     * @param prompt полный текст для токенизации
     */
    public record Prompt(String prompt) {

        public Prompt {
            Objects.requireNonNull(prompt, "prompt");
        }
    }

    /**
     * Вопрос модели: описание задачи и упорядоченный список меток.
     *
     * @param task         описание задачи (вход модели)
     * @param labels       метки-кандидаты
     * @param descriptions необязательные описания меток ({@code метка → описание})
     */
    public record Question(String task, List<String> labels, Map<String, String> descriptions) {

        public Question {
            if (task == null || task.isBlank()) {
                throw new IllegalArgumentException("Описание задачи не может быть пустым");
            }
            if (labels == null || labels.isEmpty()) {
                throw new IllegalArgumentException("Список меток не может быть пустым");
            }
            labels = List.copyOf(labels);
            descriptions = descriptions == null ? Map.of() : Map.copyOf(descriptions);
        }

        public Question(String task, List<String> labels) {
            this(task, labels, Map.of());
        }
    }
}
