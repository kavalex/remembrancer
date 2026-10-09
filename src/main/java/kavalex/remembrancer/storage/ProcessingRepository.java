package kavalex.remembrancer.storage;

/**
 * Порт доступа к singleton-записи {@code processing} (шаг 00-05).
 *
 * <p>Интерфейс отделён от реализации ({@link JdbcProcessingRepository}) — потребители
 * зависят от порта, а не от JDBC (ENGINEERING §1, ports & adapters).
 */
public interface ProcessingRepository {

    /**
     * Устанавливает активную обработку; создаёт singleton-строку при отсутствии.
     */
    void setActive(String step, String sessionId);

    /**
     * Снимает признак активной обработки.
     */
    void clear();

    /**
     * {@code true}, если идёт активная обработка (нет строки → {@code false}).
     */
    boolean isActive();

    /**
     * Текущий шаг обработки или {@code null}, если строки нет.
     */
    String getStep();

    /**
     * Проверка при старте: если {@code active=1}, а процесса с записанным PID нет —
     * запись висящая; WARN и {@link #clear()}.
     */
    void clearStaleProcessing();
}
