package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SummaryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Пересборка индексов саммари: FTS5 и {@code vec_embeddings} (шаг 04-06, FR-IDX-02,
 * FR-IDX-05, I-13, I-16, I-18).
 *
 * <p>Штатная синхронизация выполняется триггерами и в одной транзакции с записью
 * саммари, поэтому команда нужна только для восстановления после сбоя или ручного
 * вмешательства. Операция идемпотентна: повторный запуск дозаполняет {@code 0}
 * записей.
 *
 * <p>Стадии выполняются последовательно и без «частичного отката»: FTS5 пересобирается
 * первым, затем дозаполняются эмбеддинги. Сбой любой стадии пробрасывается наружу
 * (D-FAIL-FAST); повторный запуск безопасен.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ReindexService {

    private final SummaryRepository summaryRepository;
    private final EmbeddingIndexService embeddingIndexService;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    /**
     * Результат переиндексации для отображения пользователю.
     *
     * @param ftsRebuilt          число строк {@code summaries} после пересборки FTS5
     * @param embeddingsBackfilled число добавленных эмбеддингов
     */
    public record ReindexReport(int ftsRebuilt, int embeddingsBackfilled) {
    }

    /**
     * Пересобирает FTS5-индекс и дозаполняет эмбеддинги.
     *
     * @return отчёт с числами для UI
     */
    public ReindexReport reindex() {
        int ftsRebuilt = concurrencyGuard.withWriteLock(
                () -> transactionTemplate.execute(status -> summaryRepository.rebuildSearchIndex()));
        int embeddings = embeddingIndexService.backfill();
        log.info("Переиндексация: FTS={}, эмбеддингов добавлено {}", ftsRebuilt, embeddings);
        return new ReindexReport(ftsRebuilt, embeddings);
    }
}
