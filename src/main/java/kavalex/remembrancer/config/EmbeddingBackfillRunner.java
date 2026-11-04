package kavalex.remembrancer.config;

import kavalex.remembrancer.services.EmbeddingIndexService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Диагностика и бэкфилл векторного индекса при старте
 * (шаги 04-04, 05-02, 05-08; I-16, I-17).
 *
 * <p>Тонкий делегат: вся логика — в {@link EmbeddingIndexService} (ENGINEERING §2:
 * {@code config/} — инфраструктура без бизнес-логики, без SQL и транзакций).
 *
 * <p>Выполняется на {@link ApplicationReadyEvent}, а не через {@code ApplicationRunner}:
 * порядок раннеров определяется только {@code @Order}/{@code Ordered} и порядком
 * регистрации бинов, поэтому раннер мог отработать <em>до</em> того, как
 * {@code StartupInitializer} применил миграции Flyway, и упасть на отсутствующих
 * таблицах. Событие готовности публикуется строго после всех раннеров — тот же
 * приём, что в {@code PoolHealthCheck}.
 *
 * <p>Сбой диагностики не валит старт (ENGINEERING §3.4). Бэкфилл синхронный и
 * выполняется до показа окна; при большом расхождении индекса это удлиняет старт —
 * асинхронный вариант запланирован на Phase 6 (FR-PF, FR-Q).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class EmbeddingBackfillRunner {

    private final EmbeddingIndexService embeddingIndexService;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            checkAndBackfillSummaries();
        } catch (RuntimeException e) {
            log.error("Диагностика векторного индекса саммари не удалась", e);
        }
        try {
            checkAndBackfillArtifacts();
        } catch (RuntimeException e) {
            log.error("Диагностика векторного индекса артефактов не удалась", e);
        }
        try {
            checkAndBackfillKnowledge();
        } catch (RuntimeException e) {
            log.error("Диагностика векторного индекса знаний не удалась", e);
        }
    }

    private void checkAndBackfillSummaries() {
        EmbeddingIndexService.ConsistencyReport report =
                embeddingIndexService.verifyConsistency();
        if (!report.consistent()) {
            embeddingIndexService.backfill();
            embeddingIndexService.verifyConsistency();
        }
    }

    private void checkAndBackfillArtifacts() {
        EmbeddingIndexService.ConsistencyReport report =
                embeddingIndexService.verifyArtifacts();
        if (!report.consistent()) {
            embeddingIndexService.backfillArtifacts();
            embeddingIndexService.verifyArtifacts();
        }
    }

    private void checkAndBackfillKnowledge() {
        EmbeddingIndexService.ConsistencyReport report =
                embeddingIndexService.verifyKnowledge();
        if (!report.consistent()) {
            embeddingIndexService.backfillKnowledge();
            embeddingIndexService.verifyKnowledge();
        }
    }
}
