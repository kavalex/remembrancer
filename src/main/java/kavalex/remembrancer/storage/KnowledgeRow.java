package kavalex.remembrancer.storage;

import java.time.Instant;

/**
 * Строка таблицы {@code knowledge} (шаг 05-03, DATA_MODEL §3.6).
 *
 * <p>{@code category} — строка БД, а не enum: {@code storage} по ArchUnit не зависит от
 * {@code services}, где живёт {@code KnowledgeCategory}. Это тот же приём, что
 * {@code SummaryRow.level}/{@code status}. Преобразование строки в enum делает только
 * {@code KnowledgeService}.
 *
 * <p>{@code reviewAfter == null} означает «никогда не устаревает» (DATA_MODEL §3.6),
 * поэтому тип — {@link Instant}, а не {@code Optional}.
 *
 * @param knowledgeId  идентификатор {@code kn-<16 hex>}, PRIMARY KEY
 * @param category     {@code self | tool | repo | general}
 * @param scope        {@code global} или {@code topic_id} темы
 * @param displayName  отображаемое имя
 * @param slug         kebab-case, ≤ 50 символов, уникален в пределах {@code scope}
 * @param content      Markdown; {@code ""} — легальное состояние «создано, не заполнено»
 * @param version      версия знания ({@code "1"} при создании)
 * @param sources      JSON-массив URL-источников (может быть {@code null})
 * @param updated      момент последнего изменения (ISO-8601 UTC)
 * @param reviewAfter  момент следующего ревью или {@code null} — «никогда»
 * @param commitHash   git-коммит для {@code self}, иначе {@code null} (I-8)
 * @param tags         JSON-массив тегов (может быть {@code null})
 * @param needsReview  флаг «требует ревью» (FR-K-10)
 * @param source       происхождение: {@code template | user | artifact:<id>}
 */
public record KnowledgeRow(
        String knowledgeId,
        String category,
        String scope,
        String displayName,
        String slug,
        String content,
        String version,
        String sources,
        Instant updated,
        Instant reviewAfter,
        String commitHash,
        String tags,
        boolean needsReview,
        String source
) {

    /** Глобальная область: знание не привязано к теме. */
    public static final String SCOPE_GLOBAL = "global";

    /**
     * Создаёт новую запись: {@code kn-<hex>}, версия {@code "1"}, {@code needsReview = false},
     * {@code commitHash = null} (заполняется только инициализатором у {@code self}).
     */
    public static KnowledgeRow created(String category,
                                       String scope,
                                       String displayName,
                                       String slug,
                                       String content,
                                       Instant reviewAfter,
                                       String source) {
        return new KnowledgeRow(
                EntityIds.knowledge(),
                category,
                scope,
                displayName,
                slug,
                content,
                "1",
                null,
                Instant.now(),
                reviewAfter,
                null,
                null,
                false,
                source);
    }
}
