package kavalex.remembrancer.core;

import kavalex.remembrancer.llm.DialogToolProvider;
import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.ArtifactService.ArtifactDetail;
import kavalex.remembrancer.services.ArtifactService.ArtifactRef;
import kavalex.remembrancer.services.SearchService;
import kavalex.remembrancer.services.SearchService.SearchHit;
import kavalex.remembrancer.services.SummaryDetail;
import kavalex.remembrancer.services.SummaryRef;
import kavalex.remembrancer.services.SummaryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Поставщик {@code @Tool}-методов для {@code dialogChatClient} (шаг 02-06, FR-D-04).
 *
 * <p>Реализует маркер {@link DialogToolProvider}; живой код — в {@code core/}
 * (направление {@code core → llm}, ENGINEERING §1). Использует DTO из
 * {@link SummaryService} ({@link SummaryRef}, {@link SummaryDetail}) —
 * собственных DTO в {@code core/} не вводит.
 *
 * <p>Read-only инструменты: список саммари {@code listSummaries} (с лимитом),
 * точечное чтение {@code readSummary} и семантический поиск
 * {@code searchMemory} / {@code searchTopicMemory} (шаг 04-05, FR-SR-01..06).
 * При отсутствии {@code summaryId} {@code readSummary} возвращает {@code null},
 * не бросает исключение — LLM сама решит, как реагировать.
 *
 * <p>Артефакты (шаг 05-01, FR-A-01..06): {@code saveArtifact} — единственный
 * write-инструмент фазы 5 в этом классе, {@code listArtifacts}/{@code readArtifact}
 * следуют тому же принципу «метаданные в контекст, содержимое по запросу» (WF-18).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class RetrievalService implements DialogToolProvider {

    /** Дефолтный лимит списка (Phase 2). */
    private static final int DEFAULT_LIMIT = 10;

    /** Жёсткий верхний предел, чтобы LLM не запросила всю таблицу. */
    private static final int MAX_LIMIT = 50;

    /** Верхний предел выдачи поиска для контекста LLM (шаг 04-05). */
    private static final int MAX_SEARCH_LIMIT = 20;

    /** Дефолтный лимит выдачи поиска. */
    private static final int DEFAULT_SEARCH_LIMIT = 5;

    private final SummaryService summaryService;
    private final SearchService searchService;
    private final ArtifactService artifactService;

    /**
     * Возвращает последние L1-саммари в виде кратких DTO (id, дата, сниппет).
     *
     * <p>Содержимое саммари в ответ не включается — иначе контекст диалога
     * быстро раздуется (ARCHITECTURE §19.10). Для самого текста —
     * отдельный инструмент {@link #readSummary(String)}.
     *
     * <p>Лимит: при {@code null}/{@code <=0} — {@link #DEFAULT_LIMIT};
     * при превышении {@link #MAX_LIMIT} — обрезается до него.
     */
    @Tool(description = "Возвращает список последних саммари сессий (id, дата, краткий фрагмент).")
    public List<SummaryRef> listSummaries(
            @ToolParam(description = "Сколько записей вернуть", required = false) Integer limit) {
        int effective = (limit == null || limit <= 0) ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        List<SummaryRef> refs = summaryService.recentSummaries(effective);
        log.debug("listSummaries: вернули {} записей (запрошено limit={})", refs.size(), limit);
        return refs;
    }

    /**
     * Возвращает полное содержимое саммари по его идентификатору.
     *
     * <p>При отсутствии записи возвращает {@code null} — Spring AI
     * сериализует это как {@code null}-токен, модель сама решит,
     * что ответить пользователю.
     */
    @Tool(description = "Возвращает полное содержимое саммари (Markdown) по его id.")
    public SummaryDetail readSummary(
            @ToolParam(description = "Идентификатор саммари (summary_id)") String summaryId) {
        SummaryDetail detail = summaryService.findDetail(summaryId).orElse(null);
        if (detail == null) {
            log.debug("readSummary: саммари {} не найдено", summaryId);
        } else {
            log.debug("readSummary: возврат саммари {}", summaryId);
        }
        return detail;
    }

    /**
     * Семантический поиск по памяти (саммари) — гибрид FTS5 + вектор (шаг 04-05).
     *
     * <p>Возвращает только сниппеты: полный текст — через {@link #readSummary(String)}
     * (экономия контекста диалога, ARCHITECTURE §19.10).
     */
    @Tool(description = "Семантический поиск по памяти (саммари). Возвращает краткие результаты "
            + "с маркером вида, заголовком и сниппетом.")
    public List<SearchHit> searchMemory(
            @ToolParam(description = "Поисковый запрос") String query,
            @ToolParam(description = "Сколько результатов вернуть", required = false) Integer limit) {
        int effective = clampSearchLimit(limit);
        List<SearchHit> hits = searchService.search(query, effective);
        log.debug("searchMemory: «{}» → {} результатов (limit={})", query, hits.size(), effective);
        return hits;
    }

    /**
     * Семантический поиск по памяти в рамках одной темы (шаг 04-05, FR-SR-02).
     */
    @Tool(description = "Семантический поиск по памяти в рамках одной темы.")
    public List<SearchHit> searchTopicMemory(
            @ToolParam(description = "Идентификатор темы") String topicId,
            @ToolParam(description = "Поисковый запрос") String query,
            @ToolParam(description = "Сколько результатов вернуть", required = false) Integer limit) {
        int effective = clampSearchLimit(limit);
        List<SearchHit> hits = searchService.searchInTopic(topicId, query, effective);
        log.debug("searchTopicMemory: тема={}, «{}» → {} результатов",
                topicId, query, hits.size());
        return hits;
    }

    private static int clampSearchLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_SEARCH_LIMIT;
        }
        return Math.min(limit, MAX_SEARCH_LIMIT);
    }

    // --- артефакты (шаг 05-01, FR-A-01..06, WF-18) ---

    /**
     * Сохраняет артефакт (заметку, выдержку, результат поиска, черновик).
     *
     * <p>Возвращает идентификатор, чтобы LLM могла сослаться на сохранённое в ответе
     * и позже передать его в {@link #promoteToKnowledge} (шаг 05-07).
     *
     * @param type    {@code note | excerpt | search_result | draft}; {@code null} → {@code note}
     * @param topicId тема; {@code null} — «без темы»
     */
    @Tool(description = "Сохраняет артефакт (заметку, выдержку, результат поиска, черновик) в теме. "
            + "Возвращает идентификатор сохранённого артефакта.")
    public String saveArtifact(
            @ToolParam(description = "Заголовок артефакта") String title,
            @ToolParam(description = "Содержимое в Markdown") String content,
            @ToolParam(description = "Тип: note, excerpt, search_result или draft", required = false) String type,
            @ToolParam(description = "Идентификатор темы", required = false) String topicId) {
        String artifactId = artifactService.save(title, content, type, topicId);
        log.debug("saveArtifact: сохранён артефакт {}", artifactId);
        return artifactId;
    }

    /**
     * Возвращает список артефактов (id, заголовок, тип, дата) без содержимого.
     *
     * @param limit   лимит; {@code null}/{@code <=0} → 10, максимум 50
     * @param topicId если задан — только артефакты этой темы
     */
    @Tool(description = "Возвращает список артефактов (id, заголовок, тип, дата).")
    public List<ArtifactRef> listArtifacts(
            @ToolParam(description = "Сколько записей вернуть", required = false) Integer limit,
            @ToolParam(description = "Идентификатор темы", required = false) String topicId) {
        int effective = (limit == null || limit <= 0) ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        List<ArtifactRef> refs = (topicId == null || topicId.isBlank())
                ? artifactService.recent(effective)
                : artifactService.byTopic(topicId.trim(), effective);
        log.debug("listArtifacts: вернули {} записей (topicId={}, limit={})",
                refs.size(), topicId, effective);
        return refs;
    }

    /**
     * Возвращает содержимое артефакта по идентификатору.
     *
     * <p>При отсутствии записи возвращает {@code null} — как {@link #readSummary(String)};
     * исключение не бросается, LLM формулирует ответ сама.
     */
    @Tool(description = "Возвращает содержимое артефакта по идентификатору. Если артефакта нет — null.")
    public ArtifactDetail readArtifact(
            @ToolParam(description = "Идентификатор артефакта (artifact_id)") String artifactId) {
        ArtifactDetail detail = artifactService.findDetail(artifactId).orElse(null);
        if (detail == null) {
            log.debug("readArtifact: артефакт {} не найден", artifactId);
        } else {
            log.debug("readArtifact: возврат артефакта {}", artifactId);
        }
        return detail;
    }
}
