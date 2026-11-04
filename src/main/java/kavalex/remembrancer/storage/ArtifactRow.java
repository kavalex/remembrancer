package kavalex.remembrancer.storage;

import java.time.Instant;

/**
 * Строка таблицы {@code artifacts} (шаг 05-01, DATA_MODEL §3.7).
 *
 * <p>Артефакт — «сырой» материал темы: заметка, выдержка, результат веб-поиска или черновик.
 * В отличие от саммари и знаний содержимое артефакта не curated: пользователь его не вычитывает,
 * а LLM сохраняет по ходу диалога (FR-A-01..06).
 *
 * @param artifactId идентификатор вида {@code ar-<16 hex>}
 * @param topicId    тема-владелец или {@code null} («без темы»)
 * @param type       {@code note | excerpt | search_result | draft}
 * @param title      заголовок (не пустой)
 * @param content    Markdown-содержимое
 * @param source     {@code user | dialog | web_search} или {@code null}
 * @param tags       JSON-массив строк (пока не заполняется, шаг 05-01)
 * @param created    момент создания (ISO-8601 UTC)
 * @param updated    момент последнего изменения (ISO-8601 UTC)
 */
public record ArtifactRow(
        String artifactId,
        String topicId,
        String type,
        String title,
        String content,
        String source,
        String tags,
        Instant created,
        Instant updated
) {

    /** Заметка — свободный текст пользователя или LLM. */
    public static final String TYPE_NOTE = "note";

    /** Выдержка — цитата фрагмента источника. */
    public static final String TYPE_EXCERPT = "excerpt";

    /** Результат веб-поиска, сохранённый как артефакт. */
    public static final String TYPE_SEARCH_RESULT = "search_result";

    /** Черновик — незавершённый текст. */
    public static final String TYPE_DRAFT = "draft";

    /** Источник — пользователь (ручное создание). */
    public static final String SOURCE_USER = "user";

    /** Источник — диалог (LLM вызвала {@code saveArtifact}). */
    public static final String SOURCE_DIALOG = "dialog";

    /** Источник — веб-поиск (Phase 6+). */
    public static final String SOURCE_WEB_SEARCH = "web_search";

    /**
     * Создаёт артефакт с текущим временем создания — используется
     * {@code ArtifactService.save(...)}.
     */
    public static ArtifactRow created(String artifactId, String topicId, String type,
                                      String title, String content, String source) {
        Instant now = Instant.now();
        return new ArtifactRow(artifactId, topicId, type, title, content, source, null, now, now);
    }
}
