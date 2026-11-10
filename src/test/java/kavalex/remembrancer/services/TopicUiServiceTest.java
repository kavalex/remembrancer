package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TopicUiServiceTest {

    @Mock
    private TopicRepository topicRepository;

    @Mock
    private SessionRepository sessionRepository;

    @Mock
    private ConcurrencyGuard concurrencyGuard;

    private TopicUiService service;

    @BeforeEach
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        service = new TopicUiService(topicRepository, sessionRepository, concurrencyGuard, transactionTemplate);
    }

    /** Выполняет тело под локом синхронно (writer-lock сериализует, в тесте — просто прогон). */
    private void runSupplierUnderLock() {
        doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get())
                .when(concurrencyGuard).withWriteLock(any(Supplier.class));
    }

    private void runRunnableUnderLock() {
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(concurrencyGuard).withWriteLock(any(Runnable.class));
    }

    @Test
    void createAndAssign_insertsActiveTopicThenAssigns() {
        runSupplierUnderLock();
        // Свободный id: порт вставил и вернул переданную строку.
        when(topicRepository.insertIfAbsent(any(TopicRow.class)))
                .thenAnswer(call -> call.getArgument(0));

        TopicSummary assigned = service.createAndAssign("Оплата счетов", "session-1");

        assertThat(assigned.topicId()).isEqualTo("oplata-schetov");
        assertThat(assigned.displayName()).isEqualTo("Оплата счетов");
        ArgumentCaptor<TopicRow> row = ArgumentCaptor.forClass(TopicRow.class);
        verify(topicRepository).insertIfAbsent(row.capture());
        verify(sessionRepository).assignTopic("session-1", "oplata-schetov");

        assertThat(row.getValue().topicId()).isEqualTo("oplata-schetov");
        assertThat(row.getValue().displayName()).isEqualTo("Оплата счетов");
        assertThat(row.getValue().description()).isNull();
        assertThat(row.getValue().status()).isEqualTo(TopicRow.STATUS_ACTIVE);
        assertThat(row.getValue().created()).isNotNull();
    }

    /**
     * 05-audit-45: второе «Работа» не создаёт дубль в дереве тем — id совпадает,
     * значит для пользователя это одна тема. Порт возвращает существующую строку.
     */
    @Test
    void createAndAssign_whenTopicIdExists_reusesExistingTopic() {
        runSupplierUnderLock();
        when(topicRepository.insertIfAbsent(any(TopicRow.class)))
                .thenReturn(new TopicRow("rabota", "Работа", null,
                        Instant.parse("2026-01-01T00:00:00Z"), TopicRow.STATUS_ACTIVE));

        TopicSummary assigned = service.createAndAssign("Работа", "session-1");

        assertThat(assigned.topicId()).isEqualTo("rabota");
        assertThat(assigned.displayName()).isEqualTo("Работа");
        verify(sessionRepository).assignTopic("session-1", "rabota");
    }

    @Test
    void createAndAssign_whenTopicIdExists_returnsDisplayNameOfExistingTopic() {
        runSupplierUnderLock();
        // Пользователь набрал иначе («работа»), но id тот же — заголовок берётся из БД.
        when(topicRepository.insertIfAbsent(any(TopicRow.class)))
                .thenReturn(new TopicRow("rabota", "Работа (проект)", null,
                        Instant.parse("2026-01-01T00:00:00Z"), TopicRow.STATUS_ACTIVE));

        TopicSummary assigned = service.createAndAssign("работа", "session-1");

        assertThat(assigned.displayName()).isEqualTo("Работа (проект)");
    }

    /**
     * 05-audit-47: в сценарии создания темы сервис не читает через репозиторий вовсе —
     * иначе чтение шло бы через read-пул внутри writer-транзакции
     * (D-READ-POOL-JDBCTEMPLATE). Разрешение конфликта — внутри порта.
     */
    @Test
    void createAndAssign_doesNotReadThroughRepository() {
        runSupplierUnderLock();
        when(topicRepository.insertIfAbsent(any(TopicRow.class)))
                .thenAnswer(call -> call.getArgument(0));

        service.createAndAssign("Проекты", "session-1");

        verify(topicRepository, never()).findById(any());
        verify(topicRepository, never()).findActive();
    }

    @Test
    void createAndAssign_runsUnderWriteLock() {
        runSupplierUnderLock();
        when(topicRepository.insertIfAbsent(any(TopicRow.class)))
                .thenAnswer(call -> call.getArgument(0));

        service.createAndAssign("Проекты", "session-1");

        verify(concurrencyGuard).withWriteLock(any(Supplier.class));
    }

    @Test
    void createAndAssign_whenAssignFails_propagatesAndFailsFast() {
        runSupplierUnderLock();
        when(topicRepository.insertIfAbsent(any(TopicRow.class)))
                .thenAnswer(call -> call.getArgument(0));
        doThrow(new RuntimeException("assign failed"))
                .when(sessionRepository).assignTopic(any(), any());

        assertThatThrownBy(() -> service.createAndAssign("Проекты", "session-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("assign failed");
    }

    @Test
    void assignTopic_runsUnderWriteLock() {
        runRunnableUnderLock();

        service.assignTopic("session-1", "payments");

        verify(concurrencyGuard).withWriteLock(any(Runnable.class));
        verify(sessionRepository).assignTopic("session-1", "payments");
    }

    @Test
    void activeTopics_doesNotTakeWriteLock() {
        service.activeTopics();

        verifyNoInteractions(concurrencyGuard);
    }
}
