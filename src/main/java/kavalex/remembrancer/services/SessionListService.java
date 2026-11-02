package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import kavalex.remembrancer.storage.TopicRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Список сессий для UI (шаг 04-03, FR-M-06).
 *
 * <p>Маппит {@link SessionRow} в {@link SessionRef} и подставляет отображаемое имя темы
 * (иначе {@code null} — «Без темы»). Граница {@code ui ∤ storage} держится здесь:
 * UI получает только DTO.
 *
 * <p>Чтения — списочные, поэтому логирование на DEBUG (ENGINEERING §3.6).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SessionListService {

    private final SessionRepository sessionRepository;
    private final TopicRepository topicRepository;

    /**
     * Последние сессии.
     *
     * @param limit максимальное число записей (должно быть &gt; 0)
     */
    public List<SessionRef> recent(int limit) {
        return toRefs(sessionRepository.findRecent(limit), topicNames());
    }


    private Map<String, String> topicNames() {
        Map<String, String> names = new HashMap<>();
        topicRepository.findActive().forEach(t -> names.put(t.topicId(), t.displayName()));
        return names;
    }

    private List<SessionRef> toRefs(List<SessionRow> rows, Map<String, String> names) {
        log.debug("Загружено {} сессий", rows.size());
        return rows.stream().map(row -> toRef(row, names)).toList();
    }

    static SessionRef toRef(SessionRow row, Map<String, String> topicNames) {
        String displayName = row.topicId() == null ? null : topicNames.get(row.topicId());
        return new SessionRef(
                row.sessionId(),
                row.startedAt(),
                row.endedAt(),
                row.topicId(),
                displayName,
                row.messageCount(),
                row.endReason(),
                row.processed());
    }

    /**
     * Краткое представление сессии для списка.
     *
     * @param sessionId        идентификатор сессии
     * @param startedAt        начало
     * @param endedAt          завершение ({@code null} для активной)
     * @param topicId          тема ({@code null} — «без темы»)
     * @param topicDisplayName отображаемое имя темы ({@code null}, если темы нет/удалена)
     * @param messageCount     число реплик
     * @param endReason        причина завершения ({@code null} для активной)
     * @param processed        признак «разобрана»
     */
    public record SessionRef(
            String sessionId,
            Instant startedAt,
            Instant endedAt,
            String topicId,
            String topicDisplayName,
            int messageCount,
            String endReason,
            boolean processed
    ) {
    }
}
