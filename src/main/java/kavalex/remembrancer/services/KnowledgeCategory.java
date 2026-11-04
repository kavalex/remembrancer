package kavalex.remembrancer.services;

import java.util.Locale;

/**
 * Категория знания (шаг 05-03, FR-K-01, DATA_MODEL §3.6).
 *
 * <p>Enum живёт в {@code services}, а не в {@code storage}: его потребляют и {@code ui}
 * ({@code KnowledgeCommandHandler} разбирает {@code <category>}, {@code KnowledgeListView}
 * рисует категорию), и {@code core} ({@code listKnowledge}), а ArchUnit запрещает
 * {@code ui → storage} и {@code core → storage}. При этом сам {@code storage} не имеет права
 * зависеть от {@code services}. Прецедент — {@link CheckCategory}, {@link CheckStatus}.
 *
 * <p>В БД категория хранится строкой (CHECK {@code category IN ('self','tool','repo','general')});
 * {@code enum} в схеме нет. Преобразование выполняет только {@code KnowledgeService}.
 */
public enum KnowledgeCategory {

    /** Знание о владельце приложения — личность, роль, стиль работы. */
    SELF,

    /** Знание об инструменте (IDE, CLI, библиотеке). */
    TOOL,

    /** Знание о репозитории или проекте. */
    REPO,

    /** Прочие знания общего характера. */
    GENERAL;

    /**
     * Значение для колонки {@code category}.
     */
    public String dbValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Разбирает значение из БД (регистр не важен).
     *
     * @param value строковое значение категории
     * @return соответствующая константа
     * @throws IllegalArgumentException если значение {@code null} или неизвестно
     */
    public static KnowledgeCategory fromDb(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Категория знания не может быть пустой");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Неизвестная категория знания: " + value, e);
        }
    }
}
