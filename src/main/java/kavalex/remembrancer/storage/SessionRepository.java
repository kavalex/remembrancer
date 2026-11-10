package kavalex.remembrancer.storage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Порт чтения/создания сессий (шаг 01-01, DATA_MODEL §3.2, ARCHITECTURE §6).
 *
 * <p>Интерфейс отделён от JDBC-реализации ({@link JdbcSessionRepository}), чтобы
 * сервисы зависели от контракта, а не от драйвера (ENGINEERING §1, ports & adapters).
 *
 * <p>Границы: создание и чтение активной сессии — здесь; завершение сессии
 * ({@code ended_at}, {@code end_reason}, {@code archive_path}) — {@code 01-04}.
 */
public interface SessionRepository {

    /**
     * Вставляет активную сессию ({@code ended_at = NULL}, {@code end_reason = NULL}).
     */
    void insert(SessionRow session);

    /**
     * Активная сессия ({@code ended_at IS NULL}), самая поздняя по {@code started_at}.
     */
    Optional<SessionRow> findActive();

    /**
     * Сессия по идентификатору.
     */
    Optional<SessionRow> findById(String sessionId);

    /**
     * Привязывает тему к активной сессии (шаг 03-05, greeting-router, FR-D-06).
     *
     * <p>{@code UPDATE ... WHERE session_id = ? AND ended_at IS NULL} — закрытая сессия
     * не затрагивается (повторный вызов для закрытой меняет 0 строк, no-op). Тема
     * переопределяется без проверки на {@code NULL}: ручной выбор пользователя в UI
     * (03-07) тоже идёт этим методом.
     *
     * @param topicId идентификатор темы из {@code topics}; {@code null} означает «Без темы»
     */
    void assignTopic(String sessionId, String topicId);

    /**
     * Инкрементирует {@code message_count} после записи реплики.
     */
    void incrementMessageCount(String sessionId);

    /**
     * Закрывает активную сессию (шаг 01-04, WF-2 §4.2, I-1, I-2).
     *
     * <p>{@code UPDATE ... WHERE session_id = ? AND ended_at IS NULL} — однократное
     * закрытие (иммутабельность архива, FR-RP-04): повторный вызов для уже закрытой
     * сессии изменяет 0 строк (no-op).
     *
     * @param endedAt      момент завершения (ISO-8601 UTC)
     * @param endReason    {@code user_command|timeout|crash|shutdown}
     * @param archivePath  относительный путь к ZIP или {@code null} (сессия без реплик)
     * @param messageCount фактическое число реплик из {@code messages}
     */
    void closeSession(String sessionId, Instant endedAt, String endReason,
                      String archivePath, int messageCount);

    /**
     * Последние сессии, упорядоченные по {@code started_at DESC} (шаг 04-03, FR-M-06).
     *
     * <p>Включает и открытые сессии: экран истории показывает текущую тоже.
     *
     * @param limit максимальное число записей (должно быть &gt; 0)
     */
    List<SessionRow> findRecent(int limit);

    /**
     * Общее число сессий (шаг 04-03, диагностика).
     *
     * <p>{@code long} — как у остальных портов ({@code ArtifactRepository},
     * {@code KnowledgeRepository}): тип счётчика не должен зависеть от сущности
     * (05-audit-28).
     */
    long countAll();
}
