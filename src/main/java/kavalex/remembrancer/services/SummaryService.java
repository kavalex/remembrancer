package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import kavalex.remembrancer.storage.TopicRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Запись и чтение L1-саммари (шаги 02-02 write, 02-05 read).
 *
 * <p>При записи вычисляет {@code content_hash} (SHA-256 от Markdown), формирует
 * {@code SummaryRow} с {@code revision=1}, {@code status='on_clarification'},
 * {@code topic_id=NULL}, {@code level='L1'} и записывает транзакционно
 * под writer-lock (D-CONCURRENCY). FTS5-синхронизация — триггерами (I-18).
 *
 * <p>При чтении возвращает <b>DTO</b> ({@link SummaryRef}, {@link SummaryDetail}),
 * а не {@code SummaryRow}: граница слоёв {@code ui ∤ storage} держится через
 * маппинг в этом сервисе.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SummaryService {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Уровень «сводка по темам» — единственный, у которого правка повышает ревизию (05-09). */
    private static final String LEVEL_L3 = "L3";

    private final SummaryRepository summaryRepository;
    private final TopicRepository topicRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;
    private final RemembrancerProperties properties;
    @Lazy
    private final EmbeddingService embeddingService;

    /**
     * Сохраняет саммари сессии в {@code summaries}.
     *
     * <p>Вектор считается до взятия writer-лока: {@link EmbeddingService#embed(String)} —
     * HTTP-вызов, а writer-pool ограничен одним соединением (D-CONCURRENCY). В транзакции
     * остаются только {@code INSERT} и запись вектора (I-16).
     *
     * @param sessionId идентификатор сессии
     * @param content   результат суммаризации
     * @return {@code summary_id} (16 hex)
     */
    public String persistSessionSummary(String sessionId, SummaryContent content) {
        String markdown = renderMarkdown(content);
        String hash = sha256Hex(markdown);
        String model = properties.tasks().summarize().model();

        SummaryRow row = new SummaryRow(
                generateSummaryId(),
                sessionId,
                null,
                "L1",
                "on_clarification",
                1,
                hash,
                Instant.now(),
                model,
                markdown,
                null,
                null,
                null,
                null,
                null,
                null);

        float[] vector = embeddingService.embed(row.content());

        return concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            summaryRepository.insert(row);
            embeddingService.storeSummaryEmbedding(row.summaryId(), vector);
            return row.summaryId();
        }));
    }

    /**
     * Возвращает последние L1-саммари в виде кратких DTO (шаг 02-05, FR-M-02).
     *
     * <p>Для каждой записи {@code snippet} пересчитывается через {@link SummarySnippets}.
     *
     * @param limit максимальное число записей (должно быть > 0)
     */
    public List<SummaryRef> recentSummaries(int limit) {
        List<SummaryRow> rows = summaryRepository.findRecent(limit);
        log.debug("Загружено {} последних саммари (limit={})", rows.size(), limit);
        return rows.stream().map(SummaryService::toRef).toList();
    }

    /**
     * Возвращает последние актуальные L1-саммари темы (шаг 04-audit-fixup/04, FR-M-06).
     *
     * <p>Заменённые ревизии ({@code superseded_by IS NOT NULL}) не показываются — это список
     * для UI, а не история правок.
     *
     * @param topicId идентификатор темы
     * @param limit   максимальное число записей (должно быть &gt; 0)
     */
    public List<SummaryRef> recentByTopic(String topicId, int limit) {
        List<SummaryRow> rows = summaryRepository.findRecentByTopic(topicId, limit);
        log.debug("Загружено {} саммари темы {} (limit={})", rows.size(), topicId, limit);
        return rows.stream().map(SummaryService::toRef).toList();
    }

    /**
     * Возвращает полное саммари по идентификатору (шаг 02-05, FR-M-03).
     */
    public Optional<SummaryDetail> findDetail(String summaryId) {
        return summaryRepository.findById(summaryId).map(row -> {
            log.debug("Загружено саммари для детального просмотра: {}", row.summaryId());
            return toDetail(row);
        });
    }

    /**
     * Удаляет саммари и его эмбеддинг (шаг 04-01, FR-M-05, FR-M-08).
     *
     * <p>Обе записи удаляются в одной транзакции под writer-lock; порядок внутри
     * транзакции не семантичен. FTS5 чистится триггером {@code summaries_ad} (I-18).
     * Архив сессии не затрагивается (FR-M-08).
     *
     * @param summaryId идентификатор саммари
     * @throws org.springframework.dao.EmptyResultDataAccessException если записи нет
     */
    public void deleteSummary(String summaryId) {
        int deleted = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            embeddingService.deleteSummaryEmbedding(summaryId);
            return summaryRepository.deleteById(summaryId);
        }));
        if (deleted == 0) {
            throw new EmptyResultDataAccessException(
                    "Саммари не найдено: " + summaryId, 1);
        }
        log.info("Саммари удалено: {}", summaryId);
    }

    /**
     * Меняет привязку саммари к теме (шаг 04-01, FR-M-08).
     *
     * <p>Эмбеддинг не пересчитывается — содержимое саммари не изменилось.
     *
     * @param summaryId идентификатор саммари
     * @param topicId   новая тема; {@code null} — «без темы»
     * @throws IllegalArgumentException                              если темы не существует
     * @throws org.springframework.dao.EmptyResultDataAccessException если саммари нет
     */
    public void reassignSummary(String summaryId, String topicId) {
        if (topicId != null && topicRepository.findById(topicId).isEmpty()) {
            throw new IllegalArgumentException("Тема не найдена: " + topicId);
        }
        int updated = concurrencyGuard.withWriteLock(() ->
                transactionTemplate.execute(status -> summaryRepository.updateTopicId(summaryId, topicId)));
        if (updated == 0) {
            throw new EmptyResultDataAccessException(
                    "Саммари не найдено: " + summaryId, 1);
        }
        log.info("Саммари перепривязано: summaryId={}, topicId={}", summaryId, topicId);
    }

    /**
     * Применяет правку содержимого саммари из редактора (шаг 05-09, FR-EDIT-05,
     * D-EDIT-SERVICE-SUMMARY).
     *
     * <p>Ветка зависит от уровня: L1/L2 меняют {@code content}, пересчитывают
     * {@code content_hash} и <b>пересчитывают эмбеддинг</b> (номер ревизии остаётся прежним —
     * это исправление опечатки, а не новая версия); L3 дополнительно увеличивает
     * {@code revision} и пересчитывает {@code content_hash}, но вектор не трогает —
     * L3 в индекс не входит ({@code EmbeddingIndexService.INDEXED_LEVELS = L1, L2}).
     * Историю правок L3 ведёт {@code reflection_runs.l3_history} (D-L3-HISTORY-LOCATION),
     * у UI-правки нет {@code run_id}, поэтому запись истории отложена до Phase 8 (шаг 08-04).
     *
     * <p>Хеш содержимого обновляется для всех уровней: {@code ArchiveProcessingService}
     * опирается на {@code findBySessionAndHash} для идемпотентности повторной обработки
     * сессии (итерация 05-audit-fixup, шаг 02).
     *
     * <p>Вектор считается <em>до</em> взятия writer-лока (D-CONCURRENCY: единственное
     * writer-соединение не должно ждать HTTP-вызов модели), запись вектора — в той же
     * транзакции, что и {@code UPDATE} строки (I-17). FTS5 синхронизируется триггером
     * {@code summaries_au} (I-18).
     *
     * @param summaryId идентификатор саммари
     * @param content   новое Markdown-содержимое
     * @throws EmptyResultDataAccessException если записи нет
     */
    public void applyEdit(String summaryId, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Содержимое саммари не может быть пустым");
        }
        SummaryRow row = summaryRepository.findById(summaryId)
                .orElseThrow(() -> new EmptyResultDataAccessException(
                        "Саммари не найдено: " + summaryId, 1));

        boolean level3 = LEVEL_L3.equals(row.level());
        String hash = sha256Hex(content);
        int revision = level3 ? row.revision() + 1 : row.revision();
        float[] vector = level3 ? null : embeddingService.embed(content);

        int updated = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            int rows = summaryRepository.updateContentAndRevision(summaryId, content, revision, hash);
            if (!level3) {
                embeddingService.storeSummaryEmbedding(summaryId, vector);
            }
            return rows;
        }));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Саммари не найдено: " + summaryId, 1);
        }
        if (level3) {
            log.info("Саммари L3 изменено через редактор: summaryId={}, revision={} → {}",
                    summaryId, row.revision(), revision);
        } else {
            log.info("Саммари {} изменено через редактор: summaryId={}, эмбеддинг пересчитан",
                    row.level(), summaryId);
        }
    }

    /**
     * Готовит строку новой ревизии саммари, не обращаясь к БД (шаг 04-02, FR-M-05).
     *
     * <p>Отделено от записи, чтобы вызывающий мог посчитать эмбеддинг
     * ({@link EmbeddingService#embed(String)}) <em>до</em> взятия writer-лока
     * (D-CONCURRENCY), а в транзакции выполнить только {@code INSERT} и запись вектора.
     *
     * @param old     устаревающая ревизия
     * @param content новое содержимое
     * @return строка новой ревизии ({@code revision = old.revision() + 1})
     */
    SummaryRow prepareRevision(SummaryRow old, SummaryContent content) {
        String markdown = renderMarkdown(content);
        return new SummaryRow(
                generateSummaryId(),
                old.sessionId(),
                old.topicId(),
                old.level(),
                old.status(),
                old.revision() + 1,
                sha256Hex(markdown),
                Instant.now(),
                properties.tasks().summarize().model(),
                markdown,
                old.contradicts(),
                supersedesJson(old),
                null,
                old.sourceArchives(),
                old.sourceSummaries(),
                old.tags());
    }

    /**
     * Вставляет новую ревизию существующего саммари и её вектор (шаг 04-02, FR-M-05).
     *
     * <p>Открывать собственную транзакцию нельзя — вызывающий уже держит writer-lock и
     * транзакцию ({@link #persistSessionSummary} вкладывать запрещено), поэтому метод
     * помечен {@link Propagation#MANDATORY}. Вектор считается вызывающим заранее
     * (D-CONCURRENCY).
     *
     * @param row    строка новой ревизии из {@link #prepareRevision(SummaryRow, SummaryContent)}
     * @param vector вектор размерности 768 от {@code row.content()}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void persistRevision(SummaryRow row, float[] vector) {
        summaryRepository.insert(row);
        embeddingService.storeSummaryEmbedding(row.summaryId(), vector);
        log.info("Создана ревизия саммари: new={}, revision={}",
                row.summaryId(), row.revision());
    }

    /**
     * {@code supersedes} новой ревизии: массив из {@code old.supersedes} плюс идентификатор
     * старой ревизии (JSON-строка, DATA_MODEL §3.3).
     */
    static String supersedesJson(SummaryRow old) {
        String previous = old.supersedes();
        String oldId = "\"" + old.summaryId() + "\"";
        if (previous == null || previous.isBlank() || "[]".equals(previous.trim())) {
            return "[" + oldId + "]";
        }
        String trimmed = previous.trim();
        if (trimmed.endsWith("]")) {
            return trimmed.substring(0, trimmed.length() - 1) + "," + oldId + "]";
        }
        return "[" + oldId + "]";
    }

    /**
     * Маппинг {@code SummaryRow → SummaryRef} (DTO уровня сервиса).
     *
     * <p>Сниппет пересчитывается на чтении: {@code snippets} не хранится в БД.
     */
    static SummaryRef toRef(SummaryRow row) {
        return new SummaryRef(
                row.summaryId(),
                row.created(),
                SummarySnippets.snippet(row.content()));
    }

    /**
     * Маппинг {@code SummaryRow → SummaryDetail}.
     */
    static SummaryDetail toDetail(SummaryRow row) {
        return new SummaryDetail(
                row.summaryId(),
                row.created(),
                row.level(),
                row.status(),
                row.revision(),
                row.content());
    }

    /**
     * Рендерит {@code SummaryContent} в Markdown (детерминированная схема).
     *
     * <p>Секция {@code ## Суть} — всегда; остальные — только если список непуст.
     */
    static String renderMarkdown(SummaryContent content) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Суть\n\n").append(content.summary()).append("\n");
        if (!content.facts().isEmpty()) {
            sb.append("\n## Факты\n");
            for (String fact : content.facts()) {
                sb.append("- ").append(fact).append("\n");
            }
        }
        if (!content.decisions().isEmpty()) {
            sb.append("\n## Решения\n");
            for (String decision : content.decisions()) {
                sb.append("- ").append(decision).append("\n");
            }
        }
        if (!content.openQuestions().isEmpty()) {
            sb.append("\n## Открытые вопросы\n");
            for (String question : content.openQuestions()) {
                sb.append("- ").append(question).append("\n");
            }
        }
        return sb.toString();
    }

    /**
     * SHA-256 hex-строка от содержимого.
     */
    static String sha256Hex(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    /**
     * Генерирует 16-hex идентификатор саммари (8 байт → 16 hex lowercase,
     * длина согласована с session-identifier'ами).
     */
    private static String generateSummaryId() {
        byte[] bytes = new byte[8];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
