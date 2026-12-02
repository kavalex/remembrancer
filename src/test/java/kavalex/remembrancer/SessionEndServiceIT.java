package kavalex.remembrancer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionArchiveService;
import kavalex.remembrancer.services.SessionEndService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.SummarizationService;
import kavalex.remembrancer.services.SummaryContent;
import kavalex.remembrancer.services.SummaryService;
import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.ProcessingRepository;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import org.mockito.Mockito;

/**
 * Интеграционный тест шага 01-04: завершение сессии, ZIP-архив, crash-recovery.
 *
 * <p>Проверяет критерии завершения: атомарный {@code archives/YYYY-MM-DD/session-<id>.zip}
 * с {@code messages.json}/{@code metadata.json} по DATA_MODEL §4; закрытие строки
 * ({@code ended_at}/{@code end_reason}/{@code archive_path}/{@code message_count});
 * иммутабельность (повтор — no-op); сессия без реплик — без архива; crash-recovery;
 * очистку {@code chat_memory} при сохранных {@code messages}; сбой архивации оставляет
 * сессию активной и {@code processing} активным.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, SessionEndServiceIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0104-workspace")
class SessionEndServiceIT {

    /**
     * Тестовая конфигурация: заменяет {@link SummarizationService} и {@link EmbeddingModel} на mock (без LLM/Ollama).
     */
    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        SummarizationService summarizationService() {
            return mock(SummarizationService.class);
        }

        @Bean
        @Primary
        org.springframework.ai.embedding.EmbeddingModel embeddingModel() {
            org.springframework.ai.embedding.EmbeddingModel m =
                    mock(org.springframework.ai.embedding.EmbeddingModel.class);
            when(m.embed(anyString())).thenReturn(new float[768]);
            return m;
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    @Autowired
    private SessionEndService sessionEndService;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private RawPersistService rawPersistService;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private ProcessingRepository processingRepository;

    @Autowired
    private ChatMemory chatMemory;

    @Autowired
    private WorkspaceInitializer workspaceInitializer;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private SummarizationService summarizationService;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.jdbc.update("DELETE FROM SPRING_AI_CHAT_MEMORY");
        this.jdbc.update("DELETE FROM messages");
        this.jdbc.update("DELETE FROM sessions");
        this.jdbc.update("DELETE FROM summaries");
        deleteRecursively(workspaceInitializer.getWorkspaceRoot().resolve("archives"));

        // Мок SummarizationService: возвращает фиксированный SummaryContent (без LLM).
        // reset — контекст кэшируется между тестами, накопленные вызовы недопустимы.
        Mockito.reset(summarizationService);
        when(summarizationService.summarize(any())).thenReturn(new SummaryContent(
                "Тестовое саммари сессии",
                List.of("Факт 1", "Факт 2"),
                List.of("Решение 1"),
                List.of("Открытый вопрос 1")));
    }

    @Test
    void archivesSessionAndClosesRow() throws IOException {
        SessionRow session = sessionService.getOrCreateActive();
        String id = session.sessionId();
        chatMemory.add(id, new UserMessage("привет"));
        rawPersistService.persistUser(id, "привет", Instant.now());
        rawPersistService.persistAssistant(id, "здравствуй", Instant.now());

        sessionEndService.endActiveSession("user_command");

        SessionRow closed = sessionRepository.findById(id).orElseThrow();
        assertTrue(closed.endedAt() != null, "ended_at должен быть заполнен");
        assertEquals("user_command", closed.endReason());
        assertEquals(2, closed.messageCount());
        String expectedRelative = "archives/" + DATE.format(session.startedAt())
                + "/session-" + id + ".zip";
        assertEquals(expectedRelative, closed.archivePath());

        Path zip = workspaceInitializer.getWorkspaceRoot().resolve(expectedRelative);
        assertTrue(Files.exists(zip), "ZIP должен существовать: " + zip);
        // Атомарность: временного .tmp рядом не осталось.
        assertFalse(Files.exists(zip.resolveSibling(zip.getFileName() + ".tmp")));

        Map<String, String> entries = readZip(zip);
        assertEquals(List.of("messages.json", "metadata.json"),
                List.copyOf(entries.keySet()).stream().sorted().toList());

        JsonNode messages = MAPPER.readTree(entries.get("messages.json"));
        assertEquals(id, messages.get("session_id").asText());
        assertFalse(messages.has("schema_version"), "messages.json без schema_version (D-B11)");
        assertEquals(2, messages.get("messages").size());
        assertEquals("user", messages.get("messages").get(0).get("role").asText());
        assertEquals("привет", messages.get("messages").get(0).get("content").asText());
        assertFalse(messages.get("messages").get(0).get("ts").asText().isEmpty());

        JsonNode metadata = MAPPER.readTree(entries.get("metadata.json"));
        assertEquals(1, metadata.get("schema_version").asInt());
        assertEquals(id, metadata.get("session_id").asText());
        assertEquals(session.startedAt().toString(), metadata.get("started_at").asText());
        assertFalse(metadata.get("ended_at").asText().isEmpty());
        assertTrue(metadata.get("topic_id").isNull());
        assertEquals(session.model(), metadata.get("model").asText());
        assertEquals(2, metadata.get("message_count").asInt());
        assertEquals("user_command", metadata.get("end_reason").asText());

        // Саммари записано в summaries (02-02): 1 строка, level=L1, revision=1, status=on_clarification.
        Map<String, Object> summary = jdbc.queryForMap(
                "SELECT level, status, revision, topic_id, session_id, content_hash IS NOT NULL AS has_hash "
                        + "FROM summaries WHERE session_id = ?", id);
        assertEquals("L1", summary.get("level"));
        assertEquals("on_clarification", summary.get("status"));
        assertEquals(1, summary.get("revision"));
        assertNull(summary.get("topic_id"), "topic_id = NULL до Phase 3 (FR-S-05)");
        assertEquals(id, summary.get("session_id"));
        assertEquals(1, summary.get("has_hash"));

        // FTS5 синхронизирован триггерами (I-18).
        String summaryId = (String) jdbc.queryForMap(
                "SELECT summary_id FROM summaries WHERE session_id = ?", id).get("summary_id");
        Integer ftsCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries_fts WHERE summary_id = ?", Integer.class, summaryId);
        assertEquals(1, ftsCount, "summaries_fts синхронизирован триггерами (I-18)");

        // chat_memory очищен по conversationId, messages сохранены (D-B2, ARCHITECTURE §17).
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id = ?",
                Integer.class, id));
        assertEquals(2, messageRepository.findBySessionId(id).size());

        assertFalse(processingRepository.isActive(), "processing должен быть очищен");
    }

    @Test
    void repeatedEndIsNoOpAndDoesNotOverwriteArchive() throws IOException {
        SessionRow session = sessionService.getOrCreateActive();
        String id = session.sessionId();
        rawPersistService.persistUser(id, "привет", Instant.now());

        sessionEndService.endActiveSession("user_command");
        Path zip = workspaceInitializer.getWorkspaceRoot().resolve(
                sessionRepository.findById(id).orElseThrow().archivePath());
        byte[] before = Files.readAllBytes(zip);
        String endReasonBefore = sessionRepository.findById(id).orElseThrow().endReason();

        // Повторный триггер: активной сессии нет → no-op; архив не перезаписывается.
        sessionEndService.endActiveSession("timeout");

        assertEquals(endReasonBefore, sessionRepository.findById(id).orElseThrow().endReason());
        assertArrayEqualsContent(before, Files.readAllBytes(zip));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sessions", Integer.class));
    }

    @Test
    void emptySessionClosesWithoutArchive() {
        SessionRow session = sessionService.getOrCreateActive();

        sessionEndService.endActiveSession("user_command");

        SessionRow closed = sessionRepository.findById(session.sessionId()).orElseThrow();
        assertTrue(closed.endedAt() != null);
        assertEquals("user_command", closed.endReason());
        assertEquals(0, closed.messageCount());
        assertNull(closed.archivePath(), "сессия без реплик — без архива (FR-RP-07)");
        assertFalse(Files.exists(workspaceInitializer.getWorkspaceRoot()
                .resolve("archives").resolve(DATE.format(session.startedAt()))));

        // Пустая сессия — без саммари (02-02): строк в summaries нет.
        Integer summaryCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries WHERE session_id = ?",
                Integer.class, session.sessionId());
        assertEquals(0, summaryCount, "пустая сессия — без строк в summaries (D-SESSION-WITHOUT-MESSAGES)");
        Integer ftsCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries_fts", Integer.class);
        assertEquals(0, ftsCount, "пустая сессия — без строк в summaries_fts");
    }

    @Test
    void recoversCrashedSessionAsCrash() {
        SessionRow session = sessionService.getOrCreateActive();
        String id = session.sessionId();
        rawPersistService.persistUser(id, "привет", Instant.now());

        // Эмулируем старт после kill -9: та же активная строка, recover до нового диалога.
        sessionEndService.recoverCrashedSession();

        SessionRow closed = sessionRepository.findById(id).orElseThrow();
        assertEquals("crash", closed.endReason());
        assertTrue(closed.endedAt() != null);
        assertEquals("archives/" + DATE.format(session.startedAt()) + "/session-" + id + ".zip",
                closed.archivePath());
    }

    @Test
    void archiveFailureKeepsSessionActiveAndProcessingSet() {
        SessionRow session = sessionService.getOrCreateActive();
        String id = session.sessionId();
        rawPersistService.persistUser(id, "привет", Instant.now());

        SessionArchiveService failing = mock(SessionArchiveService.class);
        when(failing.archive(any(), any(), anyString(), any()))
                .thenThrow(new UncheckedIOException("boom", new IOException("boom")));

        SessionEndService failingService = new SessionEndService(
                sessionRepository, sessionService, failing, messageRepository,
                processingRepository, new kavalex.remembrancer.services.ConcurrencyGuard(),
                new org.springframework.transaction.support.TransactionTemplate(
                        new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource)),
                kavalex.remembrancer.properties.TestProperties.defaults(),
                mock(SummarizationService.class),
                mock(SummaryService.class),
                mock(kavalex.remembrancer.services.PendingOperationsService.class),
                mock(kavalex.remembrancer.services.SummarizePendingHandler.class),
                providerWithNoControl(),
                mock(org.springframework.context.ApplicationEventPublisher.class),
                mock(TaskScheduler.class),
                java.time.Clock.systemUTC());

        assertThrows(UncheckedIOException.class, () -> failingService.endActiveSession("user_command"));

        SessionRow stillActive = sessionRepository.findById(id).orElseThrow();
        assertNull(stillActive.endedAt(), "сессия остаётся активной при сбое архивации");
        assertNull(stillActive.endReason());
        assertTrue(processingRepository.isActive(), "processing не очищается при сбое");
        assertEquals("archive", processingRepository.getStep());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pending_operations", Integer.class));
    }

    private static org.springframework.beans.factory.ObjectProvider<kavalex.remembrancer.services.DialogStreamControl>
    providerWithNoControl() {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public kavalex.remembrancer.services.DialogStreamControl getObject(Object... args) {
                throw new UnsupportedOperationException();
            }

            @Override
            public kavalex.remembrancer.services.DialogStreamControl getObject() {
                throw new UnsupportedOperationException();
            }

            @Override
            public kavalex.remembrancer.services.DialogStreamControl getIfAvailable() {
                return null;
            }

            @Override
            public kavalex.remembrancer.services.DialogStreamControl getIfUnique() {
                return null;
            }
        };
    }

    @Test
    void doubleTrigger_closesSessionOnceAndCreatesSingleSummary() throws InterruptedException {
        SessionRow session = sessionService.getOrCreateActive();
        String id = session.sessionId();
        rawPersistService.persistUser(id, "привет", Instant.now());
        rawPersistService.persistAssistant(id, "ответ", Instant.now());

        // Два одновременных триггера (таймаут-монитор и /end): весь поток doEndActiveSession
        // сериализован writer-lock → второй триггер получает no-op.
        Thread timeoutTrigger = new Thread(() -> sessionEndService.endActiveSession("timeout"));
        Thread userTrigger = new Thread(() -> sessionEndService.endActiveSession("user_command"));
        timeoutTrigger.start();
        userTrigger.start();
        timeoutTrigger.join();
        userTrigger.join();

        Mockito.verify(summarizationService, Mockito.times(1)).summarize(any());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM summaries", Integer.class));
        assertEquals(1, zipCount());
        SessionRow closed = sessionRepository.findById(id).orElseThrow();
        assertTrue(closed.endedAt() != null);
        List<String> reasons = List.of("timeout", "user_command");
        assertTrue(reasons.contains(closed.endReason()));
    }

    private int zipCount() {
        Path root = workspaceInitializer.getWorkspaceRoot().resolve("archives");
        try (var stream = Files.walk(root)) {
            return (int) stream.filter(p -> p.getFileName().toString().endsWith(".zip")).count();
        } catch (IOException e) {
            return 0;
        }
    }

    private static Map<String, String> readZip(Path zip) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (InputStream in = Files.newInputStream(zip);
             ZipInputStream zis = new ZipInputStream(in, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zis.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    private static void assertArrayEqualsContent(byte[] expected, byte[] actual) {
        assertEquals(new String(expected, StandardCharsets.UTF_8),
                new String(actual, StandardCharsets.UTF_8));
    }

    private static void deleteRecursively(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
