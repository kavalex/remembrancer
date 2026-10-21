package kavalex.remembrancer.core;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Greeting-router — точка интеграции №1 WF-21 (шаг 03-05, FR-D-06, FR-G-02, FR-G-07).
 *
 * <p>Определяет тему первого сообщения сессии через {@link DecisionService#choose} и
 * применяет пороги из конфигурации:
 * <ul>
 *   <li>у сессии уже есть тема → {@link TopicDecision.KeepExisting}, <b>без инференса</b>;</li>
 *   <li>лучший кандидат строго выше {@code threshold-auto} → {@link TopicDecision.AutoAssign};</li>
 *   <li>иначе → {@link TopicDecision.NeedsSelection}: топ-3 кандидатов при вероятности не ниже
 *       {@code threshold-list}, иначе все темы.</li>
 * </ul>
 *
 * <p><b>Fail-fast без fallback</b> (D-LAYA-REPLACED, FR-G-07): недоступность модели или сбой
 * инференса propagает наружу как {@code IllegalStateException}. Тихий переход к «тема не
 * определена» скрыл бы поломку Decision-слоя от пользователя и от разработчика.
 *
 * <p><b>Потоки.</b> Инференс занимает ~300–500 мс CPU (spike 00/08), поэтому вызывающий
 * код обязан звать роутер с {@code chatExecutor}, а не с FX-потока.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TopicRouter {

    /** Сколько кандидатов показывать, когда уверенность выше порога списка (WF-6). */
    static final int TOP_CANDIDATES = 3;

    private final DecisionService decisionService;
    private final TopicRepository topicRepository;
    private final RemembrancerProperties properties;

    /**
     * Определяет тему первого сообщения.
     *
     * @param firstMessage  реплика пользователя
     * @param currentTopicId текущая тема сессии; {@code null} — темы ещё нет
     * @throws IllegalStateException модель недоступна или инференс не удался (fail-fast)
     */
    public TopicDecision route(String firstMessage, String currentTopicId) {
        if (currentTopicId != null && !currentTopicId.isBlank()) {
            return new TopicDecision.KeepExisting(currentTopicId);
        }

        List<TopicCandidate> candidates = topicRepository.findActive().stream()
                .map(TopicRouter::toCandidate)
                .toList();
        if (candidates.isEmpty()) {
            // Тем нет вовсе: классифицировать не по чему. Это не сбой модели, а состояние данных.
            log.warn("Нет активных тем — маршрутизация пропущена");
            return new TopicDecision.NeedsSelection(List.of());
        }

        Choice choice = decisionService.choose(firstMessage, candidates);
        List<ChoiceOption> options = choice.options();
        if (options.isEmpty()) {
            return new TopicDecision.NeedsSelection(List.of());
        }

        ChoiceOption best = options.get(0);
        double autoThreshold = properties.getDecision().getGreetingRouter().getThresholdAuto();
        double listThreshold = properties.getDecision().getGreetingRouter().getThresholdList();

        if (best.probability() > autoThreshold) {
            log.info("Greeting-router: авто-выбор темы {} (p={})", best.topicId(), round(best.probability()));
            return new TopicDecision.AutoAssign(best.topicId(), best.probability());
        }

        List<ChoiceOption> shown = selectForDisplay(options, listThreshold);
        log.info("Greeting-router: нужен выбор темы, кандидатов показано={} (top p={})",
                shown.size(), round(options.get(0).probability()));
        return new TopicDecision.NeedsSelection(shown);
    }

    /**
     * Отбирает кандидатов для показа: топ-3 при {@code p ≥ listThreshold}, иначе все темы.
     *
     * @param options      кандидаты, отсортированные по убыванию вероятности
     * @param listThreshold порог показа списка
     */
    private static List<ChoiceOption> selectForDisplay(List<ChoiceOption> options, double listThreshold) {
        List<ChoiceOption> aboveThreshold = options.stream()
                .filter(option -> option.probability() >= listThreshold)
                .limit(TOP_CANDIDATES)
                .toList();
        // Ни один кандидат не достиг порога списка — показываем все темы подряд (WF-6).
        return aboveThreshold.isEmpty() ? options : aboveThreshold;
    }

    private static TopicCandidate toCandidate(TopicRow row) {
        return new TopicCandidate(row.topicId(), row.displayName(), row.description());
    }

    private static String round(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}