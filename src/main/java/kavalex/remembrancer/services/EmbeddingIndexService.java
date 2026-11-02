package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.EmbeddingRepository;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Индекс эмбеддингов саммари: проверка покрытия и бэкфилл (шаг 04-04, I-16, FR-IDX-05).
 *
 * <p>Инвариант I-16 — «для каждого L1/L2-саммари ровно одна строка в {@code vec_embeddings}
 * со {@code scope='summary'}». Запись в индексе выполняется в той же транзакции, что и
 * саммари ({@code EmbeddingService.indexSummary}), поэтому расхождение возможно только
 * после сбоя или ручного вмешательства — сервис его обнаруживает и закрывает.
 *
 * <p>SQL живёт в портах {@code storage}; бизнес-логика — здесь (ENGINEERING §1).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EmbeddingIndexService {

    /** Область индекса для саммари (D-VEC-EMBEDDINGS-ONE-TABLE). */    static final List<String> INDEXED_LEVELS = List.of("L1", "L2");

    private final SummaryRepository summaryRepository;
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
     * Счётчики покрытия индекса.
     *
     * @param summaries  число L1/L2-саммари
     * @param embeddings число строк {@code vec_embeddings} со {@code scope='summary'}
     * @param consistent {@code summaries == embeddings}
     */
    public record ConsistencyReport(long summaries, long embeddings, boolean consistent) {
    }
}
