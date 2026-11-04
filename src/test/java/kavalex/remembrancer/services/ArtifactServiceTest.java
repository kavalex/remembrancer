package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.ArtifactRow;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link ArtifactService} (шаг 05-01).
 *
 * <p>Проверяется валидация входа, дефолты ({@code source = dialog}, {@code type = note}),
 * единственная вставка и индексация внутри одной транзакции под writer-lock и контракт ошибок
 * ({@code IllegalArgumentException} на вход, {@code EmptyResultDataAccessException} на
 * отсутствие записи).
 */
@ExtendWith(MockitoExtension.class)
class ArtifactServiceTest {

    @Mock
    private ArtifactRepository artifactRepository;

    @Mock
    private TopicRepository topicRepository;

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private ConcurrencyGuard concurrencyGuard;

    private ArtifactService service;

    @BeforeEach
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        service = new ArtifactService(artifactRepository, topicRepository, embeddingService,
                concurrencyGuard, transactionTemplate);
    }

    private void runSupplierUnderLock() {
        doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get())
                .when(concurrencyGuard).withWriteLock(any(Supplier.class));
    }

    @Test
    void save_unknownTypeFailsFast() {
        assertThatThrownBy(() -> service.save("Заголовок", "текст", "unknown", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("тип");
        verify(artifactRepository, never()).insert(any());
    }

    @Test
    void save_blankTitleFailsFast() {
        assertThatThrownBy(() -> service.save("   ", "текст", ArtifactRow.TYPE_NOTE, null))
                .isInstanceOf(IllegalArgumentException.class);
        verify(artifactRepository, never()).insert(any());
    }

    @Test
    void save_blankContentFailsFast() {
        assertThatThrownBy(() -> service.save("Заголовок", "", ArtifactRow.TYPE_NOTE, null))
                .isInstanceOf(IllegalArgumentException.class);
        verify(artifactRepository, never()).insert(any());
    }

    @Test
    void save_unknownTopicFailsFast() {
        when(topicRepository.findById("no-such-topic")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.save("Заголовок", "текст", ArtifactRow.TYPE_NOTE, "no-such-topic"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Тема не найдена");
        verify(artifactRepository, never()).insert(any());
    }

    @Test
    void save_insertsDialogArtifactInsideOneTransaction() {
        runSupplierUnderLock();
        when(topicRepository.findById("payments"))
                .thenReturn(Optional.of(TopicRow.active("payments", "Платежи", null)));
        float[] vector = new float[768];
        when(embeddingService.embed("Счёт за март\n\nОплатить до 10 числа")).thenReturn(vector);

        String artifactId = service.save("Счёт за март", "Оплатить до 10 числа",
                null, "payments");

        assertThat(artifactId).startsWith("ar-").hasSize(19);
        ArgumentCaptor<ArtifactRow> captor = ArgumentCaptor.forClass(ArtifactRow.class);
        verify(artifactRepository, times(1)).insert(captor.capture());

        ArtifactRow row = captor.getValue();
        assertThat(row.artifactId()).isEqualTo(artifactId);
        assertThat(row.topicId()).isEqualTo("payments");
        assertThat(row.type()).isEqualTo(ArtifactRow.TYPE_NOTE);
        assertThat(row.source()).isEqualTo(ArtifactRow.SOURCE_DIALOG);
        assertThat(row.title()).isEqualTo("Счёт за март");
        assertThat(row.content()).isEqualTo("Оплатить до 10 числа");
        assertThat(row.tags()).isNull();
        assertThat(row.created()).isNotNull().isEqualTo(row.updated());
        verify(embeddingService, times(1)).storeArtifactEmbedding(artifactId, vector);
    }

    @Test
    void save_computesVectorBeforeTakingWriteLock() {
        float[] vector = new float[768];
        when(embeddingService.embed(anyString())).thenReturn(vector);
        when(concurrencyGuard.withWriteLock(any(Supplier.class))).thenAnswer(invocation -> {
            verify(embeddingService).embed(anyString());
            return ((Supplier<?>) invocation.getArgument(0)).get();
        });

        service.save("Заголовок", "тело", ArtifactRow.TYPE_NOTE, null);

        verify(embeddingService).storeArtifactEmbedding(anyString(), eq(vector));
    }

    @Test
    void delete_removesEmbeddingAndRowInOneTransaction() {
        runSupplierUnderLock();
        when(artifactRepository.deleteById("ar-1")).thenReturn(1);

        service.delete("ar-1");

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(embeddingService, artifactRepository);
        inOrder.verify(embeddingService).deleteArtifactEmbedding("ar-1");
        inOrder.verify(artifactRepository).deleteById("ar-1");
    }

    @Test
    void indexText_includesTitleAndBody() {
        ArtifactRow row = new ArtifactRow("ar-1", null, ArtifactRow.TYPE_NOTE,
                "Заголовок", "Тело", ArtifactRow.SOURCE_DIALOG, null,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"));

        assertThat(ArtifactService.indexText(row)).isEqualTo("Заголовок\n\nТело");
    }

    @Test
    void save_blankTopicBecomesNull() {
        runSupplierUnderLock();

        String artifactId = service.save("Заметка", "текст", ArtifactRow.TYPE_EXCERPT, "  ");

        ArgumentCaptor<ArtifactRow> captor = ArgumentCaptor.forClass(ArtifactRow.class);
        verify(artifactRepository).insert(captor.capture());
        assertThat(captor.getValue().topicId()).isNull();
        assertThat(captor.getValue().type()).isEqualTo(ArtifactRow.TYPE_EXCERPT);
        assertThat(artifactId).startsWith("ar-");
        verify(topicRepository, never()).findById(anyString());
    }

    @Test
    void recent_mapsRowsToRefs() {
        Instant created = Instant.parse("2026-03-01T09:00:00Z");
        when(artifactRepository.findRecent(5)).thenReturn(List.of(
                new ArtifactRow("ar-1", null, ArtifactRow.TYPE_NOTE, "A", "body", "dialog",
                        null, created, created)));

        List<ArtifactService.ArtifactRef> refs = service.recent(5);

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).artifactId()).isEqualTo("ar-1");
        assertThat(refs.get(0).title()).isEqualTo("A");
        assertThat(refs.get(0).type()).isEqualTo(ArtifactRow.TYPE_NOTE);
        assertThat(refs.get(0).created()).isEqualTo(created);
    }

    @Test
    void findDetail_missingReturnsEmpty() {
        when(artifactRepository.findById("ar-missing")).thenReturn(Optional.empty());

        assertThat(service.findDetail("ar-missing")).isEmpty();
    }

    @Test
    void findDetail_mapsAllFields() {
        Instant created = Instant.parse("2026-03-01T09:00:00Z");
        Instant updated = Instant.parse("2026-03-02T10:00:00Z");
        when(artifactRepository.findById("ar-1")).thenReturn(Optional.of(
                new ArtifactRow("ar-1", "home", ArtifactRow.TYPE_DRAFT, "T", "C", "dialog",
                        "[\"x\"]", created, updated)));

        ArtifactService.ArtifactDetail detail = service.findDetail("ar-1").orElseThrow();

        assertThat(detail.artifactId()).isEqualTo("ar-1");
        assertThat(detail.topicId()).isEqualTo("home");
        assertThat(detail.type()).isEqualTo(ArtifactRow.TYPE_DRAFT);
        assertThat(detail.title()).isEqualTo("T");
        assertThat(detail.content()).isEqualTo("C");
        assertThat(detail.created()).isEqualTo(created);
        assertThat(detail.updated()).isEqualTo(updated);
    }

    @Test
    void delete_missingFailsFast() {
        runSupplierUnderLock();
        when(artifactRepository.deleteById("ar-missing")).thenReturn(0);

        assertThatThrownBy(() -> service.delete("ar-missing"))
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @Test
    void delete_existingRemovesRow() {
        runSupplierUnderLock();
        when(artifactRepository.deleteById("ar-1")).thenReturn(1);

        service.delete("ar-1");

        verify(artifactRepository).deleteById("ar-1");
    }

    @Test
    void reassign_unknownTopicFailsFast() {
        when(topicRepository.findById("no-such-topic")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reassign("ar-1", "no-such-topic"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Тема не найдена");
        verify(artifactRepository, never()).updateTopicId(anyString(), any());
    }

    @Test
    void reassign_missingArtifactFailsFast() {
        runSupplierUnderLock();
        when(topicRepository.findById("home"))
                .thenReturn(Optional.of(TopicRow.active("home", "Дом", null)));
        when(artifactRepository.updateTopicId("ar-missing", "home")).thenReturn(0);

        assertThatThrownBy(() -> service.reassign("ar-missing", "home"))
                .isInstanceOf(EmptyResultDataAccessException.class);
    }

    @Test
    void reassign_nullTopicDetachesArtifact() {
        runSupplierUnderLock();
        when(artifactRepository.updateTopicId("ar-1", null)).thenReturn(1);

        service.reassign("ar-1", null);

        verify(artifactRepository).updateTopicId("ar-1", null);
        verify(topicRepository, never()).findById(anyString());
    }

    @Test
    void updateContent_recomputesVectorInsideOneTransaction() {
        runSupplierUnderLock();
        ArtifactRow existing = new ArtifactRow("ar-1", null, ArtifactRow.TYPE_NOTE,
                "Заголовок", "Старое тело", ArtifactRow.SOURCE_DIALOG, null,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"));
        float[] vector = new float[768];
        when(artifactRepository.findById("ar-1")).thenReturn(Optional.of(existing));
        when(embeddingService.embed(anyString())).thenReturn(vector);
        when(artifactRepository.updateContent(eq("ar-1"), anyString(), any(Instant.class)))
                .thenReturn(1);

        service.updateContent("ar-1", "Новое тело");

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(embeddingService, artifactRepository);
        inOrder.verify(embeddingService).embed("Заголовок\n\nНовое тело");
        inOrder.verify(artifactRepository).updateContent(eq("ar-1"), eq("Новое тело"), any(Instant.class));
        inOrder.verify(embeddingService).storeArtifactEmbedding("ar-1", vector);
    }

    @Test
    void updateContent_missingArtifactFailsFast() {
        when(artifactRepository.findById("ar-missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateContent("ar-missing", "тело"))
                .isInstanceOf(EmptyResultDataAccessException.class);
        verifyNoInteractions(embeddingService);
    }

    @Test
    void updateContent_blankContentRejected() {
        assertThatThrownBy(() -> service.updateContent("ar-1", "   "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
