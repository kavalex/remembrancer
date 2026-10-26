package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.TopicIds;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

/**
 * Операции с темами для UI (шаги 03-07, 03-08, FR-G-06).
 *
 * <p>Любая запись — под {@link ConcurrencyGuard#withWriteLock} (D-CONCURRENCY): writer-pool
 * сериализует соединения, но не логические операции. Создание темы и её привязка к сессии —
 * две записи, поэтому выполняются в одной транзакции ({@link TransactionTemplate}); сбой
 * привязки откатывает и вставку, «сирота»-тема не остаётся (шаблон см. {@link TopicSeedService}).
 *
 * <p>Чтения ({@link #activeTopics()}, {@link #findById}) — без лока: идут через read-pool.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicUiService {

    private final TopicRepository topicRepository;
    private final SessionRepository sessionRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    public List<TopicSummary> activeTopics() {
        return topicRepository.findActive().stream()
                .map(t -> new TopicSummary(t.topicId(), t.displayName()))
                .toList();
    }

    public Optional<TopicSummary> findById(String topicId) {
        return topicRepository.findById(topicId)
                .map(t -> new TopicSummary(t.topicId(), t.displayName()));
    }

    /**
     * Привязывает тему (или {@code null} — «без темы») к сессии. Одиночный UPDATE,
     * сериализуется writer-lock'ом (D-CONCURRENCY).
     */
    public void assignTopic(String sessionId, String topicId) {
        concurrencyGuard.withWriteLock(() -> sessionRepository.assignTopic(sessionId, topicId));
    }

    /**
     * Создаёт тему из пользовательского имени и привязывает её к сессии — атомарно
     * (одна транзакция под writer-lock).
     *
     * @return вычисленный {@code topicId} (kebab-case), чтобы вызывающий мог выставить
     * заголовок без повторного {@code findById}
     */
    public String createAndAssign(String name, String sessionId) {
        String topicId = TopicIds.kebab(name);
        concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            topicRepository.insert(TopicRow.active(topicId, name.trim(), null));
            sessionRepository.assignTopic(sessionId, topicId);
            return null;
        }));
        log.info("Тема создана и назначена: topicId={}, sessionId={}", topicId, sessionId);
        return topicId;
    }
}
