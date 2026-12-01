package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ArchiveProcessingServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-02T08:00:00Z");
    private static final String SESSION_ID = "s-1";
    private static final String TOPIC_ID = "payments";

    @Mock
    private SummaryRepository summaryRepository;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private SessionRepository sessionRepository;

    @Mock
    private SummarizationService summarizationService;

    @Mock
    private SummaryService summaryService;

    @Mock
    private SummaryRegenerationService regenerationService;

    @InjectMocks
    private ArchiveProcessingService service;

    @Test
    void summariesOf_mapsRowsToRefs() {
        when(summaryRepository.findBySession(SESSION_ID)).thenReturn(List.of(row("sum-1")));

        List<SummaryRef> refs = service.summariesOf(SESSION_ID);

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).summaryId()).isEqualTo("sum-1");
    }

    @Test
    void summariesOf_emptySession_returnsEmptyList() {
        when(summaryRepository.findBySession(SESSION_ID)).thenReturn(List.of());

        assertThat(service.summariesOf(SESSION_ID)).isEmpty();
    }

    @Test
    void createSummary_summarizesTranscriptAndPersists() {
        List<MessageRow> transcript = List.of(
                new MessageRow(1L, SESSION_ID, "user", "привет", NOW),
                new MessageRow(2L, SESSION_ID, "assistant", "здравствуйте", NOW));
        SummaryContent content = new SummaryContent("Кратко", List.of(), List.of(), List.of());
        when(messageRepository.findBySessionId(SESSION_ID)).thenReturn(transcript);
        when(summarizationService.summarize(transcript)).thenReturn(content);
        when(sessionRepository.findById(SESSION_ID))
                .thenReturn(Optional.of(new SessionRow(SESSION_ID, NOW, NOW, TOPIC_ID,
                        "qwen2.5:14b", 2, "user_command", null, true)));
        when(summaryService.persistSessionSummary(eq(SESSION_ID), eq(TOPIC_ID), eq(content)))
                .thenReturn("sum-new");

        String summaryId = service.createSummary(SESSION_ID);

        assertThat(summaryId).isEqualTo("sum-new");
        verify(summarizationService).summarize(transcript);
        verify(summaryService).persistSessionSummary(SESSION_ID, TOPIC_ID, content);
    }

    @Test
    void createSummary_noTranscript_failsFastWithoutCallingLlm() {
        when(messageRepository.findBySessionId(SESSION_ID)).thenReturn(List.of());

        Throwable error = catchThrowable(() -> service.createSummary(SESSION_ID));

        assertThat(error).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(SESSION_ID);
        verify(summarizationService, never()).summarize(any());
        verify(summaryService, never()).persistSessionSummary(anyString(), any(), any());
    }

    @Test
    void createSummary_llmFailure_propagates() {
        List<MessageRow> transcript = List.of(
                new MessageRow(1L, SESSION_ID, "user", "привет", NOW));
        when(messageRepository.findBySessionId(SESSION_ID)).thenReturn(transcript);
        when(summarizationService.summarize(transcript))
                .thenThrow(new IllegalStateException("ollama down"));

        Throwable error = catchThrowable(() -> service.createSummary(SESSION_ID));

        assertThat(error).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ollama down");
        verify(summaryService, never()).persistSessionSummary(anyString(), any(), any());
    }

    /**
     * Шаг 04-audit-fixup/03 (I-27): повторный клик с тем же содержимым не создаёт дубликат —
     * возвращается идентификатор существующего саммари, вставки нет.
     */
    @Test
    void createSummary_sameContent_isIdempotent() {
        List<MessageRow> transcript = List.of(
                new MessageRow(1L, SESSION_ID, "user", "привет", NOW));
        SummaryContent content = new SummaryContent("Кратко", List.of(), List.of(), List.of());
        String hash = SummaryService.sha256Hex(SummaryService.renderMarkdown(content));
        when(messageRepository.findBySessionId(SESSION_ID)).thenReturn(transcript);
        when(summarizationService.summarize(transcript)).thenReturn(content);
        when(summaryRepository.findBySessionAndHash(SESSION_ID, hash))
                .thenReturn(Optional.of(row("sum-existing")));

        assertThat(service.createSummary(SESSION_ID)).isEqualTo("sum-existing");

        verify(summaryService, never()).persistSessionSummary(anyString(), any(), any());
    }

    /**
     * Шаг 04-audit-fixup/03: WF-8 шаг 4 — отличающееся содержимое добавляется новым саммари.
     */
    @Test
    void createSummary_differentContent_createsNewSummary() {
        List<MessageRow> transcript = List.of(
                new MessageRow(1L, SESSION_ID, "user", "привет", NOW));
        SummaryContent content = new SummaryContent("Другое", List.of(), List.of(), List.of());
        when(messageRepository.findBySessionId(SESSION_ID)).thenReturn(transcript);
        when(summarizationService.summarize(transcript)).thenReturn(content);
        when(sessionRepository.findById(SESSION_ID))
                .thenReturn(Optional.of(new SessionRow(SESSION_ID, NOW, NOW, TOPIC_ID,
                        "qwen2.5:14b", 2, "user_command", null, true)));
        when(summaryService.persistSessionSummary(eq(SESSION_ID), eq(TOPIC_ID), eq(content)))
                .thenReturn("sum-new");

        assertThat(service.createSummary(SESSION_ID)).isEqualTo("sum-new");

        verify(summaryService).persistSessionSummary(SESSION_ID, TOPIC_ID, content);
    }

    @Test
    void deleteSummary_delegatesToSummaryService() {
        service.deleteSummary("sum-1");

        verify(summaryService).deleteSummary("sum-1");
    }

    @Test
    void regenerate_delegatesToRegenerationService() {
        when(regenerationService.regenerate("sum-1")).thenReturn("sum-2");

        assertThat(service.regenerate("sum-1")).isEqualTo("sum-2");
        verify(regenerationService).regenerate("sum-1");
    }

    private static SummaryRow row(String summaryId) {
        return new SummaryRow(summaryId, SESSION_ID, null, "L1", "saved", 1,
                "hash-" + summaryId, NOW, "qwen2.5:7b-instruct", "Текст саммари",
                null, null, null, null, null, null);
    }
}
