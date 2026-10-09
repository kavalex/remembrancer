package kavalex.remembrancer.services;

import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Сериализует логические операции записи в SQLite (шаг 00-05, FR-CONC-02, D-CONCURRENCY).
 *
 * <p>Writer-pool с {@code maximumPoolSize=1} сериализует доступ к соединениям, но не
 * логические транзакции приложения: два потока могут последовательно использовать
 * единственное соединение и перемешать шаги одной операции. {@code ConcurrencyGuard}
 * даёт атомарность на уровне приложения.
 *
 * <p>Используется {@link ReentrantLock}{@code (true)} (fair, FIFO) — retry-операции и
 * пользовательские операции обслуживаются в порядке поступления. Интеграция в
 * репозитории и сервисы — Phase 1+ (на шаге 00-05 создаётся только сам сервис).
 */
@Service
public class ConcurrencyGuard {

    private final ReentrantLock writeLock = new ReentrantLock(true);

    /**
     * Выполняет операцию, возвращающую результат, под writer-lock (ждёт бесконечно).
     */
    public <T> T withWriteLock(Supplier<T> action) {
        writeLock.lock();
        try {
            return action.get();
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Выполняет операцию без результата под writer-lock (ждёт бесконечно).
     */
    public void withWriteLock(Runnable action) {
        withWriteLock(() -> {
            action.run();
            return null;
        });
    }

    /**
     * Выполняет операцию под writer-lock с ограничением ожидания.
     *
     * @throws IllegalStateException если блокировку не удалось получить за {@code timeout}
     */
    public <T> T withWriteLock(long timeout, TimeUnit unit, Supplier<T> action) {
        boolean acquired;
        try {
            acquired = writeLock.tryLock(timeout, unit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ожидание writer-lock прервано", e);
        }
        if (!acquired) {
            throw new IllegalStateException(
                    "Не удалось получить writer-lock за " + timeout + " " + unit);
        }
        try {
            return action.get();
        } finally {
            writeLock.unlock();
        }
    }
}
