package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import kavalex.remembrancer.services.SessionListService.SessionRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SessionListServiceTest {

    private static final Instant START = Instant.parse("2026-10-01T10:00:00Z");
    private static final Instant END = Instant.parse("2026-10-01T11:00:00Z");

    @Mock
    private SessionRepository sessionRepository;

    @Mock
    private TopicRepository topicRepository;

    @InjectMocks
    private SessionListService service;

    @Test
    void recent_mapsRowsAndResolvesTopicDisplayName() {
        when(topicRepository.findActive()).thenReturn(List.of(
                new TopicRow("payments", "Платежи", "оплата", START, "active"),
                new TopicRow("hr", "HR", "кадры", START, "active")));
        when(sessionRepository.findRecent(5)).thenReturn(List.of(
                session("s-1", "payments", 3, "user_command", true),
                session("s-2", null, 1, null, false)));

        List<SessionRef> refs = service.recent(5);

        assertThat(refs).hasSize(2);
        assertThat(refs.get(0).sessionId()).isEqualTo("s-1");
        assertThat(refs.get(0).topicDisplayName()).isEqualTo("Платежи");
        assertThat(refs.get(0).messageCount()).isEqualTo(3);
        assertThat(refs.get(0).endReason()).isEqualTo("user_command");
        assertThat(refs.get(0).processed()).isTrue();
        assertThat(refs.get(1).topicId()).isNull();
        assertThat(refs.get(1).topicDisplayName()).isNull();
        assertThat(refs.get(1).endedAt()).isNull();
    }

    @Test
    void recent_unknownTopicId_leavesDisplayNameNull() {
        when(topicRepository.findActive()).thenReturn(List.of());
        when(sessionRepository.findRecent(anyInt())).thenReturn(List.of(
                session("s-1", "deleted-topic", 2, "timeout", false)));

        List<SessionRef> refs = service.recent(10);

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).topicId()).isEqualTo("deleted-topic");
        assertThat(refs.get(0).topicDisplayName()).isNull();
    }

    @Test
    void recent_emptyRepository_returnsEmptyList() {
        when(topicRepository.findActive()).thenReturn(List.of());
        when(sessionRepository.findRecent(anyInt())).thenReturn(List.of());

        assertThat(service.recent(10)).isEmpty();
    }


    @Test
    void recent_repositoryFailure_propagates() {
        when(sessionRepository.findRecent(anyInt()))
                .thenThrow(new IllegalStateException("db down"));

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> service.recent(5)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("db down");
    }


    private static SessionRow session(String id, String topicId, int count,
                                      String endReason, boolean processed) {
        boolean ended = endReason != null;
        return new SessionRow(id, START, ended ? END : null, topicId, "qwen2.5:14b-instruct",
                count, endReason, ended ? "archives/" + id + ".zip" : null, processed);
    }
}
