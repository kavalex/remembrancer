package kavalex.remembrancer.ui;

import javafx.concurrent.Task;
import org.springframework.core.task.TaskExecutor;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Запуск фонового чтения из UI с маршалингом результата в JavaFX Application Thread
 * (05-audit-fixup/05, ENGINEERING §3.5).
 *
 * <p>Чтения из БД синхронно на FX-потоке блокируют отрисовку. Здесь работа уходит
 * на переданный {@link TaskExecutor} (в приложении — {@code chatExecutor}),
 * а обработчики {@code onSucceeded}/{@code onFailed} вызываются уже на FX-потоке
 * (это гарантирует сам {@link Task}, дополнительный {@code Platform.runLater} не нужен).
 *
 * <p>Почему {@link Task}, а не {@code CompletableFuture}: {@code Task} уже содержит
 * FX-события {@code setOnSucceeded}/{@code setOnFailed} и не требует собственного
 * пула — {@code ArchitectureTest.noNewExecutors} это подтверждает.
 */
public final class FxTasks {

    private FxTasks() {
    }

    /**
     * Выполняет {@code work} в фоне и передаёт результат либо ошибку в FX-поток.
     *
     * @param executor  исполнитель фоновых задач (однопоточный демон)
     * @param work      чтение, выполняемое вне FX-потока
     * @param onSuccess обработчик результата на FX-потоке
     * @param onError   обработчик ошибки на FX-потоке
     */
    public static <T> void run(TaskExecutor executor,
                               Supplier<T> work,
                               Consumer<T> onSuccess,
                               Consumer<Throwable> onError) {
        Task<T> task = new Task<>() {
            @Override
            protected T call() {
                return work.get();
            }
        };
        // setOnSucceeded/setOnFailed у Task уже исполняются на FX-потоке — повторный
        // Platform.runLater добавлял лишний маршалинг (05-audit-33).
        task.setOnSucceeded(event -> onSuccess.accept(task.getValue()));
        task.setOnFailed(event -> onError.accept(task.getException()));
        executor.execute(task);
    }
}
