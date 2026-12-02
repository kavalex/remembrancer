package kavalex.remembrancer.config;

import kavalex.remembrancer.services.BackgroundJobsStarter;
import kavalex.remembrancer.services.KnowledgeInitializer;
import kavalex.remembrancer.services.PendingOperationsService;
import kavalex.remembrancer.services.SessionEndService;
import kavalex.remembrancer.services.TopicSeedService;
import kavalex.remembrancer.storage.FlywayRunner;
import kavalex.remembrancer.storage.ProcessingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Оркестрация стартовой инициализации (ENGINEERING §3.4).
 *
 * <p>Выполняется один раз после подъёма контекста, до открытия главного окна:
 * применяет Flyway-миграции, очищает висящую запись {@code processing} и закрывает
 * сессию, оставшуюся активной с прошлого запуска, как {@code crash} (шаг 01-04,
 * FR-RP-05, WF-2 §4.5). Crash-recovery вызывается до первого {@code getOrCreateActive()},
 * иначе диалог продолжился бы в «мёртвой» сессии.
 * Создание workspace и дефолтных промптов остаётся в {@code @PostConstruct}
 * соответствующих компонентов — это предусловия для {@code DataSource} и
 * {@code ChatClient}, которые должны быть готовы до появления их бинов.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StartupInitializer implements ApplicationRunner {

    private final FlywayRunner flywayRunner;
    private final ProcessingRepository processingRepository;
    private final SessionEndService sessionEndService;
    private final PendingOperationsService pendingOperationsService;
    private final TopicSeedService topicSeedService;
    private final KnowledgeInitializer knowledgeInitializer;
    private final BackgroundJobsStarter backgroundJobsStarter;

    @Override
    public void run(ApplicationArguments args) {
        flywayRunner.migrate();
        // Темы нужны до первого вызова greeting-router (03-05), поэтому seeding идёт
        // до crash-recovery: пустая БД без тем — это и есть первый запуск.
        topicSeedService.seedDefaultsIfEmpty();
        // Знания инициализируются после тем: scope знания может ссылаться на topic_id.
        knowledgeInitializer.initializeIfEmpty();
        processingRepository.clearStaleProcessing();
        // Возврат прерванных операций в очередь — только после миграций: таблица
        // pending_operations создаётся Flyway, в @PostConstruct её ещё нет (шаг 06-03).
        pendingOperationsService.recoverInterruptedOperations();
        sessionEndService.recoverCrashedSession();
        // Фоновые задачи — самые последние: им нужны и миграции, и восстановленное
        // состояние очереди, и закрытая аварийная сессия (аудит фазы 06).
        backgroundJobsStarter.start();
    }
}
