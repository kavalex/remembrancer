package kavalex.remembrancer.services;

/**
 * Утилитный класс для извлечения сниппета саммари (шаг 02-04, WF-2 §4.2, шаг 14).
 *
 * <p>Единственная точка вычисления сниппета (переиспользуется в {@code 02-05}).
 * Не является Spring-бином.
 */
public final class SummarySnippets {

    private static final int MAX_LENGTH = 200;
    private static final String ELLIPSIS = "…";

    private SummarySnippets() {
    }

    /**
     * Извлекает сниппет из текста саммари.
     *
     * <p>Первая непустая строка {@code text}, обрезка до 200 символов + {@code …};
     * для {@code null}/blank — {@code ""}.
     *
     * @param text текст саммари (может быть {@code null})
     * @return сниппет (не {@code null})
     */
    public static String snippet(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String firstLine = text.lines()
                .filter(line -> !line.isBlank())
                .findFirst()
                .orElse("")
                .trim();
        if (firstLine.length() > MAX_LENGTH) {
            return firstLine.substring(0, MAX_LENGTH) + ELLIPSIS;
        }
        return firstLine;
    }
}
