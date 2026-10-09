package kavalex.remembrancer.services;

/**
 * Результат одной проверки pre-flight (шаг 00-06).
 *
 * @param name     машинное имя проверки ({@code workspace}, {@code sqlite}, {@code sqlite-vec}, ...)
 * @param category критичность
 * @param status   статус
 * @param message  человекочитаемое сообщение (для лога и DiagnosticScreen)
 */
public record CheckItem(String name, CheckCategory category, CheckStatus status, String message) {

    public boolean failed() {
        return status == CheckStatus.FAIL;
    }
}
