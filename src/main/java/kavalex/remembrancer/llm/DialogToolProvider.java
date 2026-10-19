package kavalex.remembrancer.llm;

/**
 * Маркер для Spring-бинов, предоставляющих {@code @Tool}-методы в
 * {@code dialogChatClient} (шаг 02-06, D-D4, ARCHITECTURE §4).
 *
 * <p>{@link kavalex.remembrancer.llm.ChatClientConfig} инжектит
 * {@code List<DialogToolProvider>} и передаёт элементы в
 * {@code .defaultTools(...)}. Реализации лежат в {@code core/}
 * (направление зависимостей {@code core → llm}, ENGINEERING §1).
 *
 * <p>Пустой интерфейс без методов — Spring подхватывает все бины,
 * реализующие маркер; добавление нового инструмента сводится к
 * новому бину с {@code implements DialogToolProvider} и {@code @Tool}-методами.
 */
public interface DialogToolProvider {
}
