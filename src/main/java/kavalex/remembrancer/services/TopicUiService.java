package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.TopicIds;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class TopicUiService {
    private final TopicRepository topicRepository;
    private final SessionRepository sessionRepository;

    public List<TopicSummary> activeTopics() {
        return topicRepository.findActive().stream()
                .map(t -> new TopicSummary(t.topicId(), t.displayName()))
                .toList();
    }

    public Optional<TopicSummary> findById(String topicId) {
        return topicRepository.findById(topicId)
                .map(t -> new TopicSummary(t.topicId(), t.displayName()));
    }

    public void assignTopic(String sessionId, String topicId) {
        sessionRepository.assignTopic(sessionId, topicId);
    }

    public void createAndAssign(String name, String sessionId) {
        String topicId = TopicIds.kebab(name);
        topicRepository.insert(new TopicRow(topicId, name.trim(), "", Instant.now(), TopicRow.STATUS_ACTIVE));
        sessionRepository.assignTopic(sessionId, topicId);
    }
}
