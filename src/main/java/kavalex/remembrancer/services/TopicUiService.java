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
     * Привязывает тему с заданным именем к сессии — атомарно (одна транзакция
     * под writer-lock), <b>идемпотентно по имени</b>.
     *
     * <p><b>Почему find-or-create (05-audit-45).</b> {@code topic_id} вычисляется как
     * kebab-case имени, поэтому второе «Работа» давало либо constraint violation
     * (до 05-audit-39), либо — после добавления суффиксов — неотличимый дубль в дереве
     * тем: два пункта «Работа» с разными id. Для пользователя это одна тема, поэтому
     * при совпадении id существующая тема и переиспользуется.
     *
     * <p><b>Почему без предварительного чтения (05-audit-47).</b> Проверка
     * «тема уже есть?» выполнялась через {@code findById} (read-пул) внутри
     * writer-транзакции, что нарушает D-READ-POOL-JDBCTEMPLATE. Теперь вставка и
     * разрешение конфликта — один атомарный statement порта
     * ({@link TopicRepository#insertIfAbsent}), чтения в сервисе нет вовсе.
     *
     * @param name      отображаемое имя темы (введено пользователем)
     * @param sessionId сессия, к которой привязывается тема
     * @return фактически привязанная тема: при совпадении имени — существующая,
     *         поэтому {@code displayName()} может отличаться от {@code name}
     */
    public TopicSummary createAndAssign(String name, String sessionId) {
        TopicRow newTopic = TopicRow.active(TopicIds.kebab(name), name.trim(), null);
        TopicRow assigned = concurrencyGuard.withWriteLock(
                () -> transactionTemplate.execute(status -> {
                    TopicRow topic = topicRepository.insertIfAbsent(newTopic);
                    sessionRepository.assignTopic(sessionId, topic.topicId());
                    return topic;
                }));
        log.info("Тема назначена сессии: topicId={}, sessionId={}", assigned.topicId(), sessionId);
        return new TopicSummary(assigned.topicId(), assigned.displayName());
    }
}
