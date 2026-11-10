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

    /** Верхняя граница перебора суффиксов {@code -2 … -99}. */
    private static final int MAX_TOPIC_ID_ATTEMPTS = 100;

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
        String baseId = TopicIds.kebab(name);
        String topicId = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            // Уникальность подбирается внутри транзакции под writer-lock (05-audit-39):
            // раньше второе «Работа» давало constraint violation и тема не создавалась.
            String uniqueId = uniqueTopicId(baseId);
            topicRepository.insert(TopicRow.active(uniqueId, name.trim(), null));
            sessionRepository.assignTopic(sessionId, uniqueId);
            return uniqueId;
        }));
        log.info("Тема создана и назначена: topicId={}, sessionId={}", topicId, sessionId);
        return topicId;
    }

    /**
     * Подбирает свободный {@code topic_id}: {@code payments}, {@code payments-2}, …
     *
     * <p>Зеркало {@code KnowledgeService.uniqueSlug}: суффикс добавляется к базовому
     * kebab-идентификатору, пока не найдётся незанятый. Вызывается только внутри
     * транзакции под writer-lock, поэтому проверка и вставка атомарны.
     */
    private String uniqueTopicId(String baseId) {
        if (topicRepository.findById(baseId).isEmpty()) {
            return baseId;
        }
        for (int n = 2; n < MAX_TOPIC_ID_ATTEMPTS; n++) {
            String candidate = baseId + "-" + n;
            if (topicRepository.findById(candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Не удалось подобрать уникальный topic_id для: " + baseId);
    }
}
