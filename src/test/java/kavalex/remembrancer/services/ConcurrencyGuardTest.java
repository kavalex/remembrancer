package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrencyGuardTest {

    private final ConcurrencyGuard guard = new ConcurrencyGuard();

    @Test
    void withWriteLock_serializesAccess() throws InterruptedException {
        AtomicInteger counter = new AtomicInteger(0);
        int threads = 10;
        CountDownLatch latch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                guard.withWriteLock(() -> {
                    int val = counter.get();
                    Thread.yield();
                    counter.set(val + 1);
                });
                latch.countDown();
            }).start();
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(threads, counter.get());
    }

    @Test
    void withWriteLock_reentrant() {
        guard.withWriteLock(() ->
                guard.withWriteLock(() -> {
                }));
    }
}
