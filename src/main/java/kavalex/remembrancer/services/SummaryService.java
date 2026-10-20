package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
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

    private final SummaryRepository summaryRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;
    private final RemembrancerProperties properties;
    @Lazy
    private final EmbeddingService embeddingService;

    /**
     * Сохраняет саммари сессии в {@code summaries}.
     *
     * @param sessionId идентификатор сессии
     * @param content   результат суммаризации
     * @return {@code summary_id} (16 hex)
     */
    public String persistSessionSummary(String sessionId, SummaryContent content) {
        String markdown = renderMarkdown(content);
        String hash = sha256Hex(markdown);
        String model = properties.getTasks().getSummarize().getModel();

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

        return concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            summaryRepository.insert(row);
            embeddingService.indexSummary(row.summaryId(), row.content());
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
        log.info("Загружено {} последних саммари (limit={})", rows.size(), limit);
        return rows.stream().map(SummaryService::toRef).toList();
    }

    /**
     * Возвращает полное саммари по идентификатору (шаг 02-05, FR-M-03).
     */
    public Optional<SummaryDetail> findDetail(String summaryId) {
        return summaryRepository.findById(summaryId).map(row -> {
            log.info("Загружено саммари для детального просмотра: {}", row.summaryId());
            return toDetail(row);
        });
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
