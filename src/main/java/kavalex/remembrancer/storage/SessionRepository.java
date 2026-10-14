package kavalex.remembrancer.storage;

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
     * Инкрементирует {@code message_count} после записи реплики.
     */
    void incrementMessageCount(String sessionId);
}
