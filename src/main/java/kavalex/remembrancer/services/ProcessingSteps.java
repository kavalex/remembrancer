package kavalex.remembrancer.services;

/**
 * Шаги обработки в таблице {@code processing} и правило блокировки UI (шаг 06-06, I-23).
 *
 * <p>Шаги завершения сессии — {@code archive}, {@code summarize}, {@code persist}: они
 * меняют те же таблицы, что и редактор и очередь, и на время их выполнения правка
 * запрещена, а UI блокируется оверлеем.
 *
 * <p>Шаги рефлексии ({@code reflect-*}) UI <b>не</b> блокируют
 * (D-REFLECTION-NON-BLOCKING-UI): рефлексия не удерживает writer-lock на всё время
 * работы и идёт в фоне, а пользователь должен продолжать пользоваться приложением.
 *
 * <p><b>Единый источник истины.</b> Правило живёт здесь, а не дублируется в
 * {@code EditingGuard} и {@code OverlayBlocker}: раньше каждая из них перечисляла шаги
 * сама, и правка одного списка без другого рассинхронировала блокировку с UI.
 */
public final class ProcessingSteps {

    /** Шаг «архивация сырого диалога». */
    public static final String ARCHIVE = "archive";

    /** Шаг «суммаризация». */
    public static final String SUMMARIZE = "summarize";

    /** Шаг «сохранение результата». */
    public static final String PERSIST = "persist";

    private ProcessingSteps() {
    }

    /**
     * Блокирует ли этот шаг UI и правку данных.
     *
     * @param step шаг обработки ({@code null} — обработка не идёт)
     * @return {@code true} для {@code archive}, {@code summarize}, {@code persist}
     */
    public static boolean blocksUi(String step) {
        return ARCHIVE.equals(step) || SUMMARIZE.equals(step) || PERSIST.equals(step);
    }
}
