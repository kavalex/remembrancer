package kavalex.remembrancer.storage;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;

/**
 * Генерация {@code topic_id} из отображаемого имени темы (шаг 03-04, WF-6 «Создать новую»).
 *
 * <p>Идентификатор — kebab-case: нижний регистр, латиница, слова разделены одиночным дефисом.
 * Порядок нормализации:
 * <ol>
 *   <li>NFD + удаление комбинирующих диакритических знаков — сводит «ё» к «е»;</li>
 *   <li>транслитерация кириллицы по фиксированной таблице (детерминированно, без библиотек);</li>
 *   <li>нижний регистр, любой не {@code [a-z0-9]} → дефис, схлопывание, обрезка краёв.</li>
 * </ol>
 *
 * <p>Таблица транслитерации — в константе класса намеренно: идентификаторы тем попадают в
 * {@code summaries.topic_id} и должны оставаться стабильными между запусками, поэтому
 * нельзя отдавать это на откуп locale-зависимым правилам.
 *
 * <p>Утилита статическая: bean'ом не является, состояния не имеет.
 */
public final class TopicIds {

    private static final char SEPARATOR = '-';

    /**
     * Транслитерация кириллицы в латиницу. Знаки без однозначного соответствия
     * ({@code ъ}, {@code ь}) отбрасываются, {@code й} → {@code y}.
     */
    private static final Map<Character, String> CYRILLIC = Map.ofEntries(
            Map.entry('а', "a"),  Map.entry('б', "b"),  Map.entry('в', "v"),
            Map.entry('г', "g"),  Map.entry('д', "d"),  Map.entry('е', "e"),
            Map.entry('ё', "e"),  Map.entry('ж', "zh"), Map.entry('з', "z"),
            Map.entry('и', "i"),  Map.entry('й', "y"),  Map.entry('к', "k"),
            Map.entry('л', "l"),  Map.entry('м', "m"),  Map.entry('н', "n"),
            Map.entry('о', "o"),  Map.entry('п', "p"),  Map.entry('р', "r"),
            Map.entry('с', "s"),  Map.entry('т', "t"),  Map.entry('у', "u"),
            Map.entry('ф', "f"),  Map.entry('х', "kh"), Map.entry('ц', "ts"),
            Map.entry('ч', "ch"), Map.entry('ш', "sh"), Map.entry('щ', "shch"),
            Map.entry('ъ', ""),   Map.entry('ы', "y"),  Map.entry('ь', ""),
            Map.entry('э', "e"),  Map.entry('ю', "yu"), Map.entry('я', "ya")
    );

    private TopicIds() {
    }

    /**
     * Приводит отображаемое имя к kebab-case идентификатору темы.
     *
     * <p>Правила: NFD без диакритики, транслитерация кириллицы, нижний регистр,
     * любой не {@code [a-z0-9]} заменяется дефисом, повторные дефисы схлопываются,
     * ведущие и хвостовые дефисы срезаются.
     *
     * @param displayName отображаемое имя темы
     * @return идентификатор {@code topic_id}
     * @throws IllegalArgumentException если после нормализации не осталось ни одного символа
     *         (пустая/blank строка или только знаки без транслитерации) — fail-fast, D-FAIL-FAST
     */
    public static String kebab(String displayName) {
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("Имя темы не может быть пустым");
        }

        // NFD разлагает «ё» на «е» + комбинирующий знак (U+0308); убирая знаки (\p{Mn}),
        // получаем «ё → е» без отдельного правила замены.
        String decomposed = Normalizer.normalize(displayName, Normalizer.Form.NFD)
                .replaceAll("\\p{Mn}", "")
                .toLowerCase(Locale.ROOT);

        StringBuilder sb = new StringBuilder(decomposed.length() + 8);
        boolean lastWasSeparator = true;
        for (int i = 0; i < decomposed.length(); i++) {
            char c = decomposed.charAt(i);
            String latin = CYRILLIC.get(c);
            if (latin == null) {
                latin = String.valueOf(c);
            }
            for (int j = 0; j < latin.length(); j++) {
                char t = latin.charAt(j);
                if (t >= 'a' && t <= 'z' || t >= '0' && t <= '9') {
                    sb.append(t);
                    lastWasSeparator = false;
                } else if (!lastWasSeparator) {
                    sb.append(SEPARATOR);
                    lastWasSeparator = true;
                }
            }
        }

        // Схлопывание выполнено при добавлении; остаётся срезать хвостовые дефисы.
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == SEPARATOR) {
            end--;
        }
        // Начальные дефисы уже не добавляются (lastWasSeparator инициализирован true),
        // но явная обрезка делает правило независимым от порядка итераций.
        int start = 0;
        while (start < end && sb.charAt(start) == SEPARATOR) {
            start++;
        }

        String kebab = sb.substring(start, end);
        if (kebab.isEmpty()) {
            throw new IllegalArgumentException(
                    "Имя темы не содержит символов, пригодных для topic_id: " + displayName);
        }
        return kebab;
    }
}