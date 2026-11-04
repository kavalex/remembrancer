package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты перегенерации саммари (шаг 04-02, FR-M-05/06).
 */
@ExtendWith(MockitoExtension.class)
class SummaryRegenerationServiceTest {

    @Mock
    private SummaryRepository summaryRepository;

    @Mock
    private SummaryService summaryService;

    @Mock
    private SummarizationService summarizationService;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private ConcurrencyGuard concurrencyGuard;

    private SummaryRegenerationService service;

    private static final SummaryRow OLD = new SummaryRow(
            "old-1", "session-1", "payments", "L1", "saved", 1, "hash1",
            Instant.parse("2026-10-30T10:00:00Z"), "qwen2.5:7b-instruct",
            "## Суть\n\nстарое", null, null, null, null, null, null);

    private static final SummaryRow NEW_ROW = new SummaryRow(
            "new-1", "session-1", "payments", "L1", "saved", 2, "hash2",
            Instant.parse("2026-10-30T11:00:00Z"), "qwen2.5:7b-instruct",
            "## Суть\n\nновое", null, "[\"old-1\"]", null, null, null, null);

    private static final float[] VECTOR = new float[768];

    @BeforeEach
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        service = new SummaryRegenerationService(summaryRepository, summaryService,
                summarizationService, messageRepository, embeddingService,
                concurrencyGuard, transactionTemplate);
        lenient().doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get())
                .when(concurrencyGuard).withWriteLock(any(Supplier.class));
        lenient().when(embeddingService.embed(any())).thenReturn(VECTOR);
    }

    @Test
    void regenerate_createsRevisionAndMarksOld() {
        when(summaryRepository.findById("old-1")).thenReturn(Optional.of(OLD));
        when(messageRepository.findBySessionId("session-1"))
                .thenReturn(List.of(new MessageRow(1, "session-1", "user", "привет", Instant.now())));
        SummaryContent content = new SummaryContent("новое", List.of(), List.of(), List.of());
        when(summarizationService.summarize(any())).thenReturn(content);
        when(summaryService.prepareRevision(OLD, content)).thenReturn(NEW_ROW);

        String newId = service.regenerate("old-1");

        assertThat(newId).isEqualTo("new-1");
        verify(embeddingService).embed(NEW_ROW.content());
        verify(summaryService).persistRevision(NEW_ROW, VECTOR);
        verify(summaryRepository).markSuperseded("old-1", "new-1");
    }

    @Test
    void regenerate_unknownSummary_throws() {
        when(summaryRepository.findById("nope")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.regenerate("nope"))
                .isInstanceOf(EmptyResultDataAccessException.class);

        verify(summarizationService, never()).summarize(any());
    }

    @Test
    void regenerate_l3WithoutSession_throws() {
        SummaryRow l3 = new SummaryRow("l3-1", null, "payments", "L3", "saved", 1, "h",
                Instant.now(), "m", "c", null, null, null, null, null, null);
        when(summaryRepository.findById("l3-1")).thenReturn(Optional.of(l3));

        assertThatThrownBy(() -> service.regenerate("l3-1"))
                .isInstanceOf(IllegalArgumentException.class);

        verify(summarizationService, never()).summarize(any());
    }

    @Test
    void regenerate_emptyTranscript_throws() {
        when(summaryRepository.findById("old-1")).thenReturn(Optional.of(OLD));
        when(messageRepository.findBySessionId("session-1")).thenReturn(List.of());

        assertThatThrownBy(() -> service.regenerate("old-1"))
                .isInstanceOf(IllegalStateException.class);

        verify(summarizationService, never()).summarize(any());
    }

    @Test
    void regenerate_llmFailure_propagatesAndDoesNotMark() {
        when(summaryRepository.findById("old-1")).thenReturn(Optional.of(OLD));
        when(messageRepository.findBySessionId("session-1"))
                .thenReturn(List.of(new MessageRow(1, "session-1", "user", "привет", Instant.now())));
        doThrow(new IllegalStateException("LLM недоступен"))
                .when(summarizationService).summarize(any());

        assertThatThrownBy(() -> service.regenerate("old-1"))
                .isInstanceOf(IllegalStateException.class);

        verify(summaryService, never()).persistRevision(any(), any());
        verify(summaryRepository, never()).markSuperseded(any(), any());
    }

    @Test
    void regenerate_embedFailure_propagatesAndDoesNotMark() {
        when(summaryRepository.findById("old-1")).thenReturn(Optional.of(OLD));
        when(messageRepository.findBySessionId("session-1"))
                .thenReturn(List.of(new MessageRow(1, "session-1", "user", "привет", Instant.now())));
        SummaryContent content = new SummaryContent("новое", List.of(), List.of(), List.of());
        when(summarizationService.summarize(any())).thenReturn(content);
        when(summaryService.prepareRevision(OLD, content)).thenReturn(NEW_ROW);
        when(embeddingService.embed(any())).thenThrow(new IllegalStateException("Ollama недоступна"));

        assertThatThrownBy(() -> service.regenerate("old-1"))
                .isInstanceOf(IllegalStateException.class);

        verify(summaryService, never()).persistRevision(any(), any());
        verify(summaryRepository, never()).markSuperseded(any(), any());
    }

    @Test
    void regenerate_persistFailure_doesNotMarkOld() {
        when(summaryRepository.findById("old-1")).thenReturn(Optional.of(OLD));
        when(messageRepository.findBySessionId("session-1"))
                .thenReturn(List.of(new MessageRow(1, "session-1", "user", "привет", Instant.now())));
        SummaryContent content = new SummaryContent("новое", List.of(), List.of(), List.of());
        when(summarizationService.summarize(any())).thenReturn(content);
        when(summaryService.prepareRevision(OLD, content)).thenReturn(NEW_ROW);
        doThrow(new IllegalStateException("insert упал"))
                .when(summaryService).persistRevision(NEW_ROW, VECTOR);

        assertThatThrownBy(() -> service.regenerate("old-1"))
                .isInstanceOf(IllegalStateException.class);

        verify(summaryRepository, never()).markSuperseded(any(), any());
    }
}
