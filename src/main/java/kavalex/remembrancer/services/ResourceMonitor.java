package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.OllamaTags;
import kavalex.remembrancer.llm.OllamaTagsClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Фоновый монитор доступности ресурсов (шаг 06-04, ROADMAP §9).
 *
 * <p>Раз в 30 секунд опрашивает Ollama ({@code GET /api/tags}) и публикует
 * {@link LlmAvailabilityChanged} при каждом переходе доступности. На это подписан
 * планировщик очереди: как только LLM вернулась, отложенные операции повторяются
 * сразу, не дожидаясь следующего планового тика (retry по событию).
 *
 * <p><b>Начальное состояние — «доступна»</b>: pre-flight уже проверил LLM, иначе
 * приложение не стартовало бы (I-24). Первая фоновая проверка уточняет состояние.
 *
 * <p><b>Запуск — после миграций и pre-flight</b> (аудит фазы 06): {@code start()} вызывается
 * из {@code BackgroundJobsStarter} в конце {@code StartupInitializer}. Pre-flight уже
 * опрашивал Ollama, поэтому повторного HTTP-запроса при старте нет: первая фоновая
 * проверка идёт через период из конфигурации.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResourceMonitor {

    private final OllamaTagsClient ollamaTagsClient;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Текущее состояние доступности. {@code true} — LLM отвечает.
     */
    private final AtomicBoolean available = new AtomicBoolean(true);

    @Qualifier("resourceMonitorScheduler")
    private final TaskScheduler scheduler;
    private final Clock clock;

    private ScheduledFuture<?> monitorTask;

    /**
     * Запускает фоновые проверки доступности с периодом из конфигурации.
     */
    void start(Duration period) {
        monitorTask = scheduler.scheduleWithFixedDelay(
                this::check,
                Instant.now(clock).plus(period),
                period);
    }

    /** Явная остановка задачи при закрытии контекста. */
    @PreDestroy
    void stop() {
        if (monitorTask != null) {
            monitorTask.cancel(false);
        }
    }

    /**
     * Доступна ли LLM прямо сейчас.
     *
     * <p>Используется планировщиком очереди: пока LLM недоступна, попытки выполнять
     * отложенные операции бессмысленны — они только израсходовали бы счётчик попыток.
     */
    public boolean isLlmAvailable() {
        return available.get();
    }

    /**
     * Одна проверка доступности. Ошибка опроса не бросается наружу: недоступность —
     * это состояние, а не сбой (проверка повторится через 30 секунд).
     */
    void check() {
        OllamaTags tags = ollamaTagsClient.fetch();
        boolean nowAvailable = tags.reachable();
        boolean wasAvailable = available.getAndSet(nowAvailable);
        if (wasAvailable == nowAvailable) {
            return;
        }
        if (nowAvailable) {
            log.info("LLM снова доступна ({}); отложенные операции будут повторены", tags.models().size());
        } else {
            log.warn("LLM недоступна ({}); отложенные операции ждут восстановления", tags.error());
        }
        eventPublisher.publishEvent(new LlmAvailabilityChanged(nowAvailable));
    }
}
