package kavalex.remembrancer.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.SessionRow;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Формирование ZIP-архива завершённой сессии (шаг 01-04, WF-2 §4.2, DATA_MODEL §4).
 *
 * <p>Источник — таблица {@code messages} (не {@code chat_memory}), ARCHITECTURE §17.
 * ZIP собирается в памяти и пишется во временный {@code session-<id>.zip.tmp}, затем
 * атомарно переносится в {@code archives/YYYY-MM-DD/session-<id>.zip}. {@code .zip.tmp}
 * предписан WF-2 §4.2; буферов реплик ({@code .jsonl.tmp}) не создаётся (D-NO-TMP).
 *
 * <p>Дата каталога — по {@code started_at} сессии в UTC (DATA_MODEL §4). Содержимое
 * реплик в лог не пишется (приватность, ARCHITECTURE §24).
 */
@Slf4j
@Service
public class SessionArchiveService {

    /** Версия схемы архива (DATA_MODEL §4.2). */
    static final int ARCHIVE_SCHEMA_VERSION = 1;

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final WorkspaceInitializer workspaceInitializer;

    public SessionArchiveService(WorkspaceInitializer workspaceInitializer) {
        this.workspaceInitializer = workspaceInitializer;
    }

    /**
     * Создаёт архив непустой сессии.
     *
     * @param messages реплики сессии ({@code ORDER BY ts, id}); вызывающий гарантирует непустоту
     * @param endedAt  момент завершения — тот же, что пишется в {@code sessions.ended_at}
     * @return относительный путь к архиву, напр. {@code archives/2026-10-09/session-a1b2c3.zip}
     */
    public String archive(SessionRow session, List<MessageRow> messages, String endReason,
                          Instant endedAt) {
        String date = DATE.format(session.startedAt());
        Path dir = workspaceInitializer.getWorkspaceRoot().resolve("archives").resolve(date);
        Path zip = dir.resolve("session-" + session.sessionId() + ".zip");
        Path tmp = dir.resolve("session-" + session.sessionId() + ".zip.tmp");

        try {
            Files.createDirectories(dir);
            byte[] messagesJson = toMessagesJson(session, messages);
            byte[] metadataJson = toMetadataJson(session, messages.size(), endReason, endedAt);

            try (OutputStream out = Files.newOutputStream(tmp);
                 ZipOutputStream zipOut = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                writeEntry(zipOut, "messages.json", messagesJson);
                writeEntry(zipOut, "metadata.json", metadataJson);
            }

            moveAtomically(tmp, zip);
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new UncheckedIOException("Не удалось создать архив для " + session.sessionId(), e);
        }

        String relative = "archives/" + date + "/session-" + session.sessionId() + ".zip";
        log.info("Создан архив сессии {}: {} ({} реплик)",
                session.sessionId(), relative, messages.size());
        return relative;
    }

    private byte[] toMessagesJson(SessionRow session, List<MessageRow> messages) throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("session_id", session.sessionId());
        List<Map<String, Object>> rows = messages.stream()
                .map(m -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("ts", m.ts().toString());
                    row.put("role", m.role());
                    row.put("content", m.content());
                    return row;
                })
                .toList();
        root.put("messages", rows);
        return MAPPER.writeValueAsBytes(root);
    }

    private byte[] toMetadataJson(SessionRow session, int messageCount, String endReason,
                                  Instant endedAt) throws IOException {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("schema_version", ARCHIVE_SCHEMA_VERSION);
        metadata.put("session_id", session.sessionId());
        metadata.put("started_at", session.startedAt().toString());
        metadata.put("ended_at", endedAt.toString());
        metadata.put("topic_id", session.topicId());
        metadata.put("model", session.model());
        metadata.put("message_count", messageCount);
        metadata.put("end_reason", endReason);
        return MAPPER.writeValueAsBytes(metadata);
    }

    private static void writeEntry(ZipOutputStream zipOut, String name, byte[] content)
            throws IOException {
        zipOut.putNextEntry(new ZipEntry(name));
        zipOut.write(content);
        zipOut.closeEntry();
    }

    private static void moveAtomically(Path tmp, Path target) {
        try {
            Files.move(tmp, target,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warn("Атомарное перемещение архива не поддержано ({}), fallback без ATOMIC_MOVE",
                    e.toString());
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException fallback) {
                throw new UncheckedIOException("Не удалось переместить архив " + target, fallback);
            }
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Не удалось удалить временный файл {}: {}", path, e.toString());
        }
    }
}
