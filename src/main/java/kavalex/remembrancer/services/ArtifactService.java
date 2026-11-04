package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.ArtifactRow;
import kavalex.remembrancer.storage.EntityIds;
import kavalex.remembrancer.storage.TopicRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Операции с артефактами (шаг 05-01, FR-A-01..06).
 *
 * <p>Единственная точка записи таблицы {@code artifacts}: {@code core/} и {@code ui/}
 * видят только этот сервис и его DTO ({@link ArtifactRef}, {@link ArtifactDetail}),
 * но не {@link ArtifactRepository} (границы слоёв, ENGINEERING §1).
 *
 * <p>Запись — под {@link ConcurrencyGuard#withWriteLock} и в одной транзакции
 * ({@link TransactionTemplate}, D-CONCURRENCY). Чтения идут через read-pool без лока.
 *
 * <p>Индексация в {@code vec_embeddings} ({@code scope='artifact'}) выполняется в той же
 * транзакции, что и запись артефакта (шаг 05-02, I-17, D-VEC-UNIQUE-LOGICAL-KEY). Вектор
 * считается до взятия writer-лока: {@link EmbeddingService#embed(String)} — HTTP-вызов, а
 * writer-pool ограничен одним соединением (D-CONCURRENCY).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactService {

    /** Допустимые типы артефакта — дублируют CHECK схемы (fail-fast до запроса в БД). */
    private static final Set<String> ALLOWED_TYPES = Set.of(
            ArtifactRow.TYPE_NOTE,
            ArtifactRow.TYPE_EXCERPT,
            ArtifactRow.TYPE_SEARCH_RESULT,
            ArtifactRow.TYPE_DRAFT);

    private final ArtifactRepository artifactRepository;
    private final TopicRepository topicRepository;
    private final EmbeddingService embeddingService;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    /**
     * Сохраняет новый артефакт и возвращает его идентификатор.
     *
     * @param title   заголовок, не пустой
     * @param content Markdown-содержимое, не пустое
     * @param type    {@code note | excerpt | search_result | draft}; {@code null} → {@code note}
     * @param topicId тема или {@code null}/пустая строка — «без темы»
     * @return идентификатор вида {@code ar-<16 hex>}
     * @throws IllegalArgumentException если заголовок/содержимое пусты, тип неизвестен
     *                                  или темы не существует
     */
    public String save(String title, String content, String type, String topicId) {
        String effectiveType = (type == null || type.isBlank()) ? ArtifactRow.TYPE_NOTE : type.trim();
        if (!ALLOWED_TYPES.contains(effectiveType)) {
            throw new IllegalArgumentException("Неизвестный тип артефакта: " + type);
        }
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Заголовок артефакта не может быть пустым");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Содержимое артефакта не может быть пустым");
        }
        String effectiveTopicId = validateTopic(topicId);

        ArtifactRow row = ArtifactRow.created(
                EntityIds.artifact(),
                effectiveTopicId,
                effectiveType,
                title.trim(),
                content,
                ArtifactRow.SOURCE_DIALOG);

        float[] vector = embeddingService.embed(indexText(row));

        concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            artifactRepository.insert(row);
            embeddingService.storeArtifactEmbedding(row.artifactId(), vector);
            return null;
        }));

        log.info("Артефакт сохранён: artifactId={}, type={}, topicId={}",
                row.artifactId(), row.type(), row.topicId());
        return row.artifactId();
    }

    /** Последние артефакты (WF-18: содержимое — только по запросу). */
    public List<ArtifactRef> recent(int limit) {
        return toRefs(artifactRepository.findRecent(limit));
    }

    /** Артефакты темы по убыванию даты создания. */
    public List<ArtifactRef> byTopic(String topicId, int limit) {
        return toRefs(artifactRepository.findByTopic(topicId, limit));
    }

    /** Полное содержимое артефакта; {@code Optional.empty()} — записи нет. */
    public Optional<ArtifactDetail> findDetail(String artifactId) {
        return artifactRepository.findById(artifactId).map(ArtifactService::toDetail);
    }

    /**
     * Удаляет артефакт.
     *
     * @throws EmptyResultDataAccessException если записи нет
     */
    public void delete(String artifactId) {
        int deleted = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            embeddingService.deleteArtifactEmbedding(artifactId);
            return artifactRepository.deleteById(artifactId);
        }));
        if (deleted == 0) {
            throw new EmptyResultDataAccessException("Артефакт не найден: " + artifactId, 1);
        }
        log.info("Артефакт удалён: {}", artifactId);
    }

    /**
     * Заменяет содержимое артефакта и пересчитывает эмбеддинг (шаг 05-09, FR-EDIT-05, I-17).
     *
     * <p>Вектор считается <strong>до</strong> взятия writer-лока: {@code embed(...)} — HTTP-вызов
     * к Ollama, а writer-pool ограничен одним соединением (D-CONCURRENCY). В транзакции остаётся
     * только запись строки и сохранение вектора, поэтому I-17 («сущность и вектор атомарны»)
     * сохраняется по смыслу.
     *
     * @throws EmptyResultDataAccessException если артефакта нет
     */
    public void updateContent(String artifactId, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Содержимое артефакта не может быть пустым");
        }
        ArtifactRow row = artifactRepository.findById(artifactId)
                .orElseThrow(() -> new EmptyResultDataAccessException("Артефакт не найден: " + artifactId, 1));
        float[] vector = embeddingService.embed(row.title() + "\n\n" + content);

        int updated = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            int rows = artifactRepository.updateContent(artifactId, content, Instant.now());
            embeddingService.storeArtifactEmbedding(artifactId, vector);
            return rows;
        }));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Артефакт не найден: " + artifactId, 1);
        }
        log.info("Артефакт изменён: artifactId={}, длина={}", artifactId, content.length());
    }

    /**
     * Меняет привязку артефакта к теме.
     *
     * @param topicId новая тема; {@code null}/пустая строка — «без темы»
     * @throws IllegalArgumentException      если темы не существует
     * @throws EmptyResultDataAccessException если артефакта нет
     */
    public void reassign(String artifactId, String topicId) {
        String effectiveTopicId = validateTopic(topicId);
        int updated = concurrencyGuard.withWriteLock(() ->
                transactionTemplate.execute(status ->
                        artifactRepository.updateTopicId(artifactId, effectiveTopicId)));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Артефакт не найден: " + artifactId, 1);
        }
        log.info("Артефакт перепривязан: artifactId={}, topicId={}", artifactId, effectiveTopicId);
    }

    /**
     * Текст для эмбеддинга: заголовок + тело (шаг 05-02).
     *
     * <p>Заголовок участвует в семантике: запрос «заметка про встречу с X» должен находить
     * артефакт с заголовком «Встреча с X», даже если тело — расшифровка.
     */
    static String indexText(ArtifactRow row) {
        return row.title() + "\n\n" + row.content();
    }

    private String validateTopic(String topicId) {
        if (topicId == null || topicId.isBlank()) {
            return null;
        }
        String trimmed = topicId.trim();
        if (topicRepository.findById(trimmed).isEmpty()) {
            throw new IllegalArgumentException("Тема не найдена: " + trimmed);
        }
        return trimmed;
    }

    private static List<ArtifactRef> toRefs(List<ArtifactRow> rows) {
        log.debug("Загружено {} артефактов", rows.size());
        return rows.stream()
                .map(r -> new ArtifactRef(r.artifactId(), r.title(), r.type(), r.created()))
                .toList();
    }

    private static ArtifactDetail toDetail(ArtifactRow row) {
        return new ArtifactDetail(
                row.artifactId(),
                row.topicId(),
                row.type(),
                row.title(),
                row.content(),
                row.created(),
                row.updated());
    }

    /**
     * Краткое представление артефакта для списков (WF-18: содержимое не включается).
     *
     * @param artifactId идентификатор
     * @param title      заголовок
     * @param type       тип
     * @param created    дата создания
     */
    public record ArtifactRef(String artifactId, String title, String type, Instant created) {
    }

    /**
     * Полное представление артефакта — отдаётся {@code readArtifact} и редактору.
     */
    public record ArtifactDetail(
            String artifactId,
            String topicId,
            String type,
            String title,
            String content,
            Instant created,
            Instant updated) {
    }
}
