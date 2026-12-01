package kavalex.remembrancer.services;

/**
 * Результат одной проверки pre-flight (шаг 00-06; инструкции — шаг 06-02).
 *
 * @param name        машинное имя проверки ({@code workspace}, {@code sqlite}, {@code sqlite-vec}, ...)
 * @param category    критичность
 * @param status      статус
 * @param message     человекочитаемое сообщение (для лога и DiagnosticScreen)
 * @param instruction что именно сделать, чтобы устранить проблему; {@code null} — если
 *                    для этой проверки нет конкретного действия и берётся общая подсказка
 *                    из i18n-бандла по ключу {@code error.<name>}
 */
public record CheckItem(String name, CheckCategory category, CheckStatus status, String message,
                        String instruction) {

    /**
     * Проверка без инструкции: подсказка берётся из i18n-бандла.
     */
    public CheckItem(String name, CheckCategory category, CheckStatus status, String message) {
        this(name, category, status, message, null);
    }

    public boolean failed() {
        return status == CheckStatus.FAIL;
    }
}
