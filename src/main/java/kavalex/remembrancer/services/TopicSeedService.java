package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Seeding дефолтных тем при первом запуске (шаг 03-04, FR-G-06).
 *
 * <p>Срабатывает <b>только</b> при пустой таблице {@code topics}: темы, созданные
 * пользователем («Создать новую», 03-05), не затрагиваются, повторные запуски не дублируют
 * строки. Проверка «пусто» и вставка выполняются в одной транзакции под writer-lock
 * (D-CONCURRENCY, тот же шаблон, что в {@link SummaryService} и {@link SessionEndService}).
 *
 * <p>Источник тем — {@code application.yml} ({@code remembrancer.topics.defaults}); в коде
 * дефолтного списка нет (ENGINEERING §8, «Дубль дефолта»).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TopicSeedService {

    private final TopicRepository topicRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;
    private final RemembrancerProperties properties;

    /**
     * Добавляет дефолтные темы, если таблица пуста.
     *
     * @return число вставленных тем ({@code 0}, если seeding не потребовался)
     */
    public int seedDefaultsIfEmpty() {
        List<RemembrancerProperties.Topics.DefaultTopic> defaults = properties.getTopics().getDefaults();
        if (defaults.isEmpty()) {
            log.warn("Список дефолтных тем пуст — таблица topics останется пустой");
            return 0;
        }

        Integer inserted = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            if (topicRepository.countAll() > 0) {
                return 0;
            }
            for (RemembrancerProperties.Topics.DefaultTopic topic : defaults) {
                topicRepository.insert(TopicRow.active(
                        topic.getTopicId(), topic.getDisplayName(), topic.getDescription()));
            }
            return defaults.size();
        }));

        int count = inserted == null ? 0 : inserted;
        if (count > 0) {
            log.info("Добавлены дефолтные темы: count={}", count);
        } else {
            log.info("Дефолтные темы не добавлялись: таблица topics не пуста");
        }
        return count;
    }
}