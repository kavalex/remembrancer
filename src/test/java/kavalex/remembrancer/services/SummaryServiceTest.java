package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты операций удаления и перепривязки саммари (шаг 04-01, FR-M-05, FR-M-08).
 */
@ExtendWith(MockitoExtension.class)
class SummaryServiceTest {

    @Mock
    private SummaryRepository summaryRepository;

    @Mock
    private TopicRepository topicRepository;

    @Mock
    private ConcurrencyGuard concurrencyGuard;

    @Mock
    private EmbeddingService embeddingService;

    private SummaryService service;

    @BeforeEach
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        RemembrancerProperties properties = TestProperties.defaults();
        service = new SummaryService(summaryRepository, topicRepository, concurrencyGuard,
                transactionTemplate, properties, embeddingService);
    }

    /** Прогоняет Supplier-тело под локом синхронно. */
    private void runSupplierUnderLock() {
        doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get())
                .when(concurrencyGuard).withWriteLock(any(Supplier.class));
    }

    @Test
    void deleteSummary_removesEmbeddingAndRowInOneTransaction() {
        runSupplierUnderLock();
        when(summaryRepository.deleteById("s-1")).thenReturn(1);

        service.deleteSummary("s-1");

        verify(embeddingService).deleteSummaryEmbedding("s-1");
        verify(summaryRepository).deleteById("s-1");
        verify(concurrencyGuard).withWriteLock(any(Supplier.class));
    }

    @Test
    void deleteSummary_unknownId_throwsEmptyResult() {
        runSupplierUnderLock();
        when(summaryRepository.deleteById("missing")).thenReturn(0);

        assertThatThrownBy(() -> service.deleteSummary("missing"))
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @Test
    void deleteSummary_repositoryFailure_propagates() {
        runSupplierUnderLock();
        doThrow(new IllegalStateException("диск недоступен"))
                .when(summaryRepository).deleteById("s-1");

        assertThatThrownBy(() -> service.deleteSummary("s-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void reassignSummary_nullTopic_updatesWithoutCheckingTopics() {
        runSupplierUnderLock();
        when(summaryRepository.updateTopicId("s-1", null)).thenReturn(1);

        service.reassignSummary("s-1", null);

        verify(summaryRepository).updateTopicId("s-1", null);
        verify(topicRepository, never()).findById(any());
        verify(embeddingService, never()).deleteSummaryEmbedding(any());
    }

    @Test
    void reassignSummary_unknownTopic_throwsAndWritesNothing() {
        when(topicRepository.findById("nope")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reassignSummary("s-1", "nope"))
                .isInstanceOf(IllegalArgumentException.class);

        verify(summaryRepository, never()).updateTopicId(any(), any());
    }

    @Test
    void reassignSummary_knownTopic_updates() {
        runSupplierUnderLock();
        when(topicRepository.findById("payments"))
                .thenReturn(Optional.of(TopicRow.active("payments", "Платежи", null)));
        when(summaryRepository.updateTopicId("s-1", "payments")).thenReturn(1);

        service.reassignSummary("s-1", "payments");

        verify(summaryRepository).updateTopicId("s-1", "payments");
    }

    @Test
    void reassignSummary_missingRow_throwsEmptyResult() {
        runSupplierUnderLock();
        when(summaryRepository.updateTopicId("s-1", null)).thenReturn(0);

        assertThatThrownBy(() -> service.reassignSummary("s-1", null))
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @Test
    void reassignSummary_doesNotTouchEmbedding() {
        runSupplierUnderLock();
        when(summaryRepository.updateTopicId("s-1", null)).thenReturn(1);

        service.reassignSummary("s-1", null);

        verify(embeddingService, never()).storeSummaryEmbedding(any(), any());
        verify(embeddingService, never()).embed(any());
    }

    @Test
    void recentByTopic_usesFilteredRepositoryQuery() {
        when(summaryRepository.findRecentByTopic("t-1", 50)).thenReturn(List.of(row("s-1", null)));

        List<SummaryRef> refs = service.recentByTopic("t-1", 50);

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).summaryId()).isEqualTo("s-1");
        verify(summaryRepository).findRecentByTopic("t-1", 50);
    }

    @Test
    void summaryRefAndDetailMapping_areDtoOnly() {
        Instant created = Instant.parse("2026-10-30T10:00:00Z");
        assertThat(SummaryService.toRef(new kavalex.remembrancer.storage.SummaryRow(
                "s-1", "sess", null, "L1", "saved", 1, "hash", created, "m",
                "контент", null, null, null, null, null, null)).snippet())
                .isEqualTo("контент");
    }

    @Test
    void supersedesJson_emptyPrevious_createsSingleElementArray() {
        kavalex.remembrancer.storage.SummaryRow old = row("old-1", null);
        assertThat(SummaryService.supersedesJson(old)).isEqualTo("[\"old-1\"]");
    }

    @Test
    void supersedesJson_existingArray_appendsId() {
        kavalex.remembrancer.storage.SummaryRow old = row("old-2", "[\"old-1\"]");
        assertThat(SummaryService.supersedesJson(old)).isEqualTo("[\"old-1\",\"old-2\"]");
    }

    @Test
    void supersedesJson_emptyArray_createsSingleElement() {
        kavalex.remembrancer.storage.SummaryRow old = row("old-1", "[]");
        assertThat(SummaryService.supersedesJson(old)).isEqualTo("[\"old-1\"]");
    }

    private static kavalex.remembrancer.storage.SummaryRow row(String id, String supersedes) {
        return new kavalex.remembrancer.storage.SummaryRow(
                id, "sess", "payments", "L1", "saved", 2, "h",
                Instant.parse("2026-10-30T10:00:00Z"), "m", "c",
                null, supersedes, null, null, null, null);
    }

    @Test
    void persistRevision_incrementsRevisionAndInheritsFields() {
        kavalex.remembrancer.storage.SummaryRow old = row("old-1", null);
        SummaryContent content = new SummaryContent("новое", List.of(), List.of(), List.of());

        kavalex.remembrancer.storage.SummaryRow inserted = service.prepareRevision(old, content);
        float[] vector = new float[768];
        service.persistRevision(inserted, vector);

        org.mockito.ArgumentCaptor<kavalex.remembrancer.storage.SummaryRow> captor =
                org.mockito.ArgumentCaptor.forClass(kavalex.remembrancer.storage.SummaryRow.class);
        verify(summaryRepository).insert(captor.capture());
        kavalex.remembrancer.storage.SummaryRow stored = captor.getValue();

        assertThat(stored.summaryId()).isEqualTo(inserted.summaryId());
        assertThat(stored.revision()).isEqualTo(3);
        assertThat(stored.topicId()).isEqualTo("payments");
        assertThat(stored.level()).isEqualTo("L1");
        assertThat(stored.supersedes()).isEqualTo("[\"old-1\"]");
        assertThat(stored.contentHash()).isNotEqualTo("h");
        verify(embeddingService).storeSummaryEmbedding(inserted.summaryId(), vector);
    }

    @Test
    void applyEdit_l1_recomputesHashAndEmbeddingWithoutRevisionChange() {
        runSupplierUnderLock();
        kavalex.remembrancer.storage.SummaryRow existing = row("l1-1", null);
        when(summaryRepository.findById("l1-1")).thenReturn(Optional.of(existing));
        when(embeddingService.embed("новый текст")).thenReturn(new float[768]);
        when(summaryRepository.updateContentAndRevision(any(), any(), any(Integer.class).intValue(), any()))
                .thenReturn(1);

        service.applyEdit("l1-1", "новый текст");

        org.mockito.ArgumentCaptor<Integer> revision =
                org.mockito.ArgumentCaptor.forClass(Integer.class);
        org.mockito.ArgumentCaptor<String> hash =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(summaryRepository).updateContentAndRevision(
                org.mockito.ArgumentMatchers.eq("l1-1"),
                org.mockito.ArgumentMatchers.eq("новый текст"), revision.capture(), hash.capture());
        assertThat(revision.getValue()).isEqualTo(existing.revision());
        assertThat(hash.getValue()).isEqualTo(SummaryService.sha256Hex("новый текст"));
        verify(embeddingService).storeSummaryEmbedding(
                org.mockito.ArgumentMatchers.eq("l1-1"), any(float[].class));
    }

    @Test
    void applyEdit_l1_embedsBeforeTakingWriteLock() {
        runSupplierUnderLock();
        kavalex.remembrancer.storage.SummaryRow existing = row("l1-1", null);
        when(summaryRepository.findById("l1-1")).thenReturn(Optional.of(existing));
        when(embeddingService.embed("новый текст")).thenReturn(new float[768]);
        when(summaryRepository.updateContentAndRevision(any(), any(), any(Integer.class).intValue(), any()))
                .thenReturn(1);
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(
                embeddingService, concurrencyGuard, summaryRepository);

        service.applyEdit("l1-1", "новый текст");

        order.verify(embeddingService).embed("новый текст");
        order.verify(concurrencyGuard).withWriteLock(any(Supplier.class));
        order.verify(summaryRepository).updateContentAndRevision(any(), any(), any(Integer.class).intValue(), any());
    }

    @Test
    void applyEdit_l1_embedFailure_writesNothing() {
        kavalex.remembrancer.storage.SummaryRow existing = row("l1-1", null);
        when(summaryRepository.findById("l1-1")).thenReturn(Optional.of(existing));
        when(embeddingService.embed("новый текст")).thenThrow(new IllegalStateException("Ollama недоступна"));

        assertThatThrownBy(() -> service.applyEdit("l1-1", "новый текст"))
                .isInstanceOf(IllegalStateException.class);

        verify(summaryRepository, never()).updateContentAndRevision(any(), any(), any(Integer.class).intValue(), any());
        verify(concurrencyGuard, never()).withWriteLock(any(Supplier.class));
    }

    @Test
    void applyEdit_l3_incrementsRevisionAndRecomputesHashWithoutEmbedding() {
        runSupplierUnderLock();
        kavalex.remembrancer.storage.SummaryRow existing = new kavalex.remembrancer.storage.SummaryRow(
                "l3-1", null, "payments", "L3", "saved", 5, "old-hash",
                Instant.parse("2026-10-30T10:00:00Z"), "m", "c",
                null, null, null, null, null, null);
        when(summaryRepository.findById("l3-1")).thenReturn(Optional.of(existing));
        when(summaryRepository.updateContentAndRevision(any(), any(), any(Integer.class).intValue(), any()))
                .thenReturn(1);

        service.applyEdit("l3-1", "новая сводка");

        org.mockito.ArgumentCaptor<Integer> revision = org.mockito.ArgumentCaptor.forClass(Integer.class);
        org.mockito.ArgumentCaptor<String> hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(summaryRepository).updateContentAndRevision(
                org.mockito.ArgumentMatchers.eq("l3-1"),
                org.mockito.ArgumentMatchers.eq("новая сводка"), revision.capture(), hash.capture());
        assertThat(revision.getValue()).isEqualTo(6);
        assertThat(hash.getValue()).isEqualTo(SummaryService.sha256Hex("новая сводка"));
        verify(embeddingService, never()).embed(any());
        verify(embeddingService, never()).storeSummaryEmbedding(any(), any(float[].class));
    }

    @Test
    void applyEdit_missingRowThrows() {
        when(summaryRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.applyEdit("missing", "текст"))
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @Test
    void applyEdit_blankContentRejected() {
        assertThatThrownBy(() -> service.applyEdit("l1-1", "  "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
