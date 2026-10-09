package kavalex.remembrancer.config;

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
 * применяет Flyway-миграции и затем очищает висящую запись {@code processing}.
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

    @Override
    public void run(ApplicationArguments args) {
        flywayRunner.migrate();
        processingRepository.clearStaleProcessing();
    }
}
