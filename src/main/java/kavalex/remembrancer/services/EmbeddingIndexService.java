package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.ArtifactRow;
import kavalex.remembrancer.storage.EmbeddingRepository;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Индекс эмбеддингов саммари, артефактов и знаний: проверка покрытия и бэкфилл
 * (шаги 04-04, 05-02, 05-08; I-16, I-17, FR-IDX-05).
 *
 * <p>Инвариант — «для каждой индексируемой сущности ровно одна строка в {@code vec_embeddings}
 * со своим {@code scope}». Запись в индексе выполняется в той же транзакции, что и сущность
 * ({@code EmbeddingService.storeSummaryEmbedding}/{@code storeArtifactEmbedding}), поэтому
 * расхождение возможно
 * только после сбоя или ручного вмешательства — сервис его обнаруживает и закрывает.
 *
 * <p>SQL живёт в портах {@code storage}; бизнес-логика — здесь (ENGINEERING §1).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EmbeddingIndexService {

    /** Уровни саммари, участвующие в индексе (D-VEC-EMBEDDINGS-ONE-TABLE). */
    static final List<String> INDEXED_LEVELS = List.of(
            SummaryLevel.L1.dbValue(), SummaryLevel.L2.dbValue());

    private final SummaryRepository summaryRepository;
    private final ArtifactRepository artifactRepository;
    private final KnowledgeRepository knowledgeRepository;
    private final EmbeddingRepository embeddingRepository;
    private final EmbeddingService embeddingService;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    /**
     * Проверяет соответствие числа саммари и числа эмбеддингов.
     *
     * <p>Диагностика не валит старт (ENGINEERING §3.4): расхождение — WARNING.
     *
     * @return счётчики и признак согласованности
     */
    public ConsistencyReport verifyConsistency() {
        long summaries = summaryRepository.countByLevels(INDEXED_LEVELS);
        long embedded = embeddingRepository.countByScope(EmbeddingService.SUMMARY_SCOPE);
        boolean consistent = summaries == embedded;
        if (consistent) {
            log.debug("Индекс саммари согласован: {} записей", summaries);
        } else {
            log.warn("Расхождение индекса саммари (I-16): саммари={}, эмбеддингов={}",
                    summaries, embedded);
        }
        return new ConsistencyReport(summaries, embedded, consistent);
    }

    /**
     * Доиндексирует саммари, у которых нет строки в {@code vec_embeddings}.
     *
     * <p>Вектор считается вне транзакции и вне {@code ConcurrencyGuard} (вызов модели —
     * дорогая внешняя операция), запись — короткой транзакцией под блокировкой writer'а.
     * Иначе бэкфилл заблокировал бы единственный writer-поток (D-CONCURRENCY).
     *
     * <p>Идемпотентно: повторный вызов возвращает {@code 0}. Ошибка модели пробрасывается
     * (D-FAIL-FAST, без молчаливого пропуска).
     *
     * @return число добавленных эмбеддингов
     */
    public int backfill() {
        List<SummaryRow> missing = summaryRepository.findWithoutEmbedding();
        if (missing.isEmpty()) {
            log.debug("Бэкфилл эмбеддингов не требуется");
            return 0;
        }
        int indexed = 0;
        for (SummaryRow row : missing) {
            float[] vector = embeddingService.embed(row.content());
            concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
                embeddingService.storeSummaryEmbedding(row.summaryId(), vector);
                return null;
            }));
            indexed++;
        }
        log.info("Бэкфилл эмбеддингов: {} записей", indexed);
        return indexed;
    }

    /**
     * Проверяет соответствие числа артефактов и числа их эмбеддингов (шаг 05-02, I-17).
     *
     * @return счётчики и признак согласованности
     */
    public ConsistencyReport verifyArtifacts() {
        long artifacts = artifactRepository.countAll();
        long embedded = embeddingRepository.countByScope(EmbeddingService.ARTIFACT_SCOPE);
        boolean consistent = artifacts == embedded;
        if (consistent) {
            log.debug("Индекс артефактов согласован: {} записей", artifacts);
        } else {
            log.warn("Расхождение индекса артефактов (I-17): артефактов={}, эмбеддингов={}",
                    artifacts, embedded);
        }
        return new ConsistencyReport(artifacts, embedded, consistent);
    }

    /**
     * Доиндексирует артефакты без строки в {@code vec_embeddings} (шаг 05-02).
     *
     * <p>Схема та же, что у {@link #backfill()}: вектор считается вне транзакции и вне
     * {@code ConcurrencyGuard}, запись — короткой транзакцией под блокировкой writer'а.
     *
     * @return число добавленных эмбеддингов
     */
    public int backfillArtifacts() {
        List<ArtifactRow> missing = artifactRepository.findWithoutEmbedding();
        if (missing.isEmpty()) {
            log.debug("Бэкфилл эмбеддингов артефактов не требуется");
            return 0;
        }
        int indexed = 0;
        for (ArtifactRow row : missing) {
            float[] vector = embeddingService.embed(ArtifactService.indexText(row));
            concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
                embeddingService.storeArtifactEmbedding(row.artifactId(), vector);
                return null;
            }));
            indexed++;
        }
        log.info("Бэкфилл эмбеддингов артефактов: {} записей", indexed);
        return indexed;
    }

    /**
     * Проверяет соответствие числа знаний и числа их эмбеддингов (шаг 05-08, I-17).
     *
     * @return счётчики и признак согласованности
     */
    public ConsistencyReport verifyKnowledge() {
        long knowledge = knowledgeRepository.countAll();
        long embedded = embeddingRepository.countByScope(EmbeddingService.KNOWLEDGE_SCOPE);
        boolean consistent = knowledge == embedded;
        if (consistent) {
            log.debug("Индекс знаний согласован: {} записей", knowledge);
        } else {
            log.warn("Расхождение индекса знаний (I-17): знаний={}, эмбеддингов={}",
                    knowledge, embedded);
        }
        return new ConsistencyReport(knowledge, embedded, consistent);
    }

    /**
     * Доиндексирует знания без строки в {@code vec_embeddings} (шаг 05-08).
     *
     * <p>Схема та же, что у {@link #backfill()} и {@link #backfillArtifacts()}: вектор
     * считается вне транзакции и вне {@code ConcurrencyGuard}, запись — короткой
     * транзакцией под блокировкой writer'а.
     *
     * @return число добавленных эмбеддингов
     */
    public int backfillKnowledge() {
        List<KnowledgeRow> missing = knowledgeRepository.findWithoutEmbedding();
        if (missing.isEmpty()) {
            log.debug("Бэкфилл эмбеддингов знаний не требуется");
            return 0;
        }
        int indexed = 0;
        for (KnowledgeRow row : missing) {
            float[] vector = embeddingService.embed(KnowledgeService.indexText(row));
            concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
                embeddingService.storeKnowledgeEmbedding(row.knowledgeId(), vector);
                return null;
            }));
            indexed++;
        }
        log.info("Бэкфилл эмбеддингов знаний: {} записей", indexed);
        return indexed;
    }

    /**
     * Счётчики покрытия индекса.
     *
     * @param summaries  число сущностей
     * @param embeddings число строк {@code vec_embeddings} соответствующего scope
     * @param consistent {@code summaries == embeddings}
     */
    public record ConsistencyReport(long summaries, long embeddings, boolean consistent) {
    }
}
