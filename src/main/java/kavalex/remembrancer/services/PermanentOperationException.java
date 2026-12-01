package kavalex.remembrancer.services;

/**
 * Неустранимая ошибка отложенной операции (шаг 06-03).
 *
 * <p>Повтор такой операции не имеет смысла: повторно завершить её нельзя (например, у
 * сессии нет реплик, из которых строится саммари). Очередь в этом случае сразу помечает
 * операцию как {@code failed}, не расходуя остальные попытки.
 */
public class PermanentOperationException extends RuntimeException {

    public PermanentOperationException(String message) {
        super(message);
    }

    public PermanentOperationException(String message, Throwable cause) {
        super(message, cause);
    }
}
