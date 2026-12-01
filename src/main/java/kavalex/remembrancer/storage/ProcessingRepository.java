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
     *
     * <p>Сбрасывается и шаг: в строке остаётся {@code step = 'cleanup'} — значение
     * означает «обработка не идёт». Иначе шаг последней операции навсегда остался бы
     * в базе, и по {@link #getStep()} нельзя было бы отличить «идёт» от «закончилось».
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
     * Шаг <b>активной</b> обработки; {@code null}, если обработка не идёт.
     *
     * <p>Отдельный метод вместо пары {@link #isActive()} + {@link #getStep()}: один
     * запрос вместо двух (значения читаются согласованно) и ясная семантика —
     * «шаг идущей операции», а не «последний записанный шаг» (I-23).
     */
    String getActiveStep();

    /**
     * Проверка при старте: если {@code active=1}, а процесса с записанным PID нет —
     * запись висящая; WARN и {@link #clear()}.
     */
    void clearStaleProcessing();
}
