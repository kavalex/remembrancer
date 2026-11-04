package kavalex.remembrancer.services;

/**
 * Ошибка валидации пользовательского ввода, несущая <em>ключ</em> ресурса, а не готовый текст
 * (итерация 05-audit-fixup, шаг 03; ENGINEERING §8 — сервисы не локализуют сообщения).
 *
 * <p>Рендеринг выполняет UI-слой: {@code EditCoordinator} передаёт {@link #messageKey()} в
 * {@code I18n.get(...)}. Поэтому одно и то же исключение показывает русский текст в ru-локали
 * и английский в en-локали.
 *
 * <p>Наследуется от {@link IllegalArgumentException}, чтобы существующие обработчики
 * некорректного пользовательского ввода продолжали работать без изменений.
 */
public class ValidationException extends IllegalArgumentException {

    private final String messageKey;

    /**
     * @param messageKey ключ ресурса, например {@code edit.validation.soul}
     */
    public ValidationException(String messageKey) {
        super(messageKey);
        this.messageKey = messageKey;
    }

    /** Ключ ресурса для локализации сообщения. */
    public String messageKey() {
        return messageKey;
    }
}
