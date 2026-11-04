package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SummaryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Пересборка индексов: FTS5 и {@code vec_embeddings} для саммари, артефактов и знаний
 * (шаги 04-06, 05-02, 05-08; FR-IDX-02, FR-IDX-04, FR-IDX-05, I-13, I-16, I-17, I-18).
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
     * @param ftsRebuilt           число строк {@code summaries} после пересборки FTS5
     * @param embeddingsBackfilled число добавленных эмбеддингов саммари и артефактов
     * @param knowledgeBackfilled  число добавленных эмбеддингов знаний
     */
    public record ReindexReport(int ftsRebuilt, int embeddingsBackfilled, int knowledgeBackfilled) {
    }

    /**
     * Пересобирает FTS5-индекс и дозаполняет эмбеддинги всех видов.
     *
     * <p>Порядок стадий не семантичен (разные scope), но фиксирован ради читаемости:
     * FTS5 → саммари → артефакты → знания. Каждый шаг идёт своей короткой транзакцией,
     * поэтому сбой любой стадии пробрасывается наружу, а повторный запуск безопасен.
     *
     * @return отчёт с числами для UI
     */
    public ReindexReport reindex() {
        int ftsRebuilt = concurrencyGuard.withWriteLock(
                () -> transactionTemplate.execute(status -> summaryRepository.rebuildSearchIndex()));
        int embeddings = embeddingIndexService.backfill() + embeddingIndexService.backfillArtifacts();
        int knowledge = embeddingIndexService.backfillKnowledge();
        log.info("Переиндексация: FTS={}, саммари и артефакты +{}, знания +{}",
                ftsRebuilt, embeddings, knowledge);
        return new ReindexReport(ftsRebuilt, embeddings, knowledge);
    }
}
