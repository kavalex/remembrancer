package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.ProcessingStepChanged;
import kavalex.remembrancer.services.ProcessingSteps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Блокировка интерфейса на время критичных операций (шаг 06-06, I-23,
 * D-REFLECTION-NON-BLOCKING-UI).
 *
 * <p>Оверлей показывается <b>только</b> на шагах {@code archive}, {@code summarize},
 * {@code persist} — тех, которые меняют данные и держат writer-lock. Шаги рефлексии
 * ({@code reflect-*}) UI не блокируют: рефлексия идёт в фоне, и пользователь должен
 * продолжать работать с приложением.
 *
 * <p><b>Почему нужен именно оверлей, а не только блокировка правки.</b> Шаги
 * {@code archive}…{@code persist} меняют те же таблицы, что и редактор, но блокируют
 * не только правку данных, но и ввод в чат: во время завершения сессии новая реплика
 * попала бы в уже закрываемую сессию.
 *
 * <p><b>Состояние — из события, а не из опроса базы.</b> Оверлей включается по событию
 * {@link ProcessingStepChanged} (публикует {@code SessionEndService}) и выключается по
 * событию снятия активности. Опрос базы в цикле означал бы лишние запросы и задержку
 * включения; кроме того, опрос не отличил бы «шаг идёт» от «шаг записан» — ровно та
 * ошибка, из-за которой правка блокировалась навсегда (аудит 2026-11-20).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OverlayBlocker {

    private final I18n i18n;

    /** Контейнер окна, в который добавляется оверлей. */
    private StackPane host;

    /** Создаётся лениво — вместе с первым показом. */
    private StackPane overlay;

    /**
     * Привязывает блокировщик к контейнеру окна (вызывается при построении главного
     * окна).
     */
    public void attach(StackPane host) {
        this.host = host;
    }

    /**
     * Шаг обработки изменился — обновляем блокировку.
     *
     * <p>Событие приходит из фонового потока, интерфейс трогаем только на FX-потоке.
     */
    @EventListener
    public void onStepChanged(ProcessingStepChanged event) {
        Platform.runLater(() -> apply(event.step()));
    }

    /**
     * Включает или выключает оверлей по шагу обработки.
     */
    void apply(String step) {
        if (host == null) {
            return;
        }
        if (ProcessingSteps.blocksUi(step)) {
            show();
        } else {
            hide();
        }
    }

    /**
     * Активна ли блокировка сейчас.
     */
    public boolean isBlocked() {
        return overlay != null && overlay.getParent() != null;
    }

    private void show() {
        if (overlay == null) {
            overlay = new StackPane();
            overlay.setStyle("-fx-background-color: rgba(0, 0, 0, 0.45);");
            overlay.setPickOnBounds(true);
            Label label = new Label(i18n.get("overlay.blocked"));
            label.setStyle("-fx-text-fill: white; -fx-font-size: 14px;");
            overlay.getChildren().add(label);
        }
        if (overlay.getParent() == null) {
            host.getChildren().add(overlay);
            log.debug("UI заблокирован: идёт операция завершения сессии");
        }
    }

    private void hide() {
        if (overlay != null && overlay.getParent() != null) {
            host.getChildren().remove(overlay);
            log.debug("UI разблокирован");
        }
    }
}
