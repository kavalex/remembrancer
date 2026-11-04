package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.EntityIds;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.TopicIds;
import kavalex.remembrancer.storage.TopicRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Курируемая база знаний: создание, оглавление, чтение, ревью (шаг 05-03, FR-K-01..04).
 *
 * <p>Любая запись — под {@link ConcurrencyGuard#withWriteLock} + {@link TransactionTemplate}
 * (D-CONCURRENCY): writer-pool сериализует соединения, но не логические операции.
 *
 * <p>Сервис — единственное место, где строка БД {@code category} превращается в
 * {@link KnowledgeCategory} и обратно. {@code storage} о enum не знает (ArchUnit).
 *
 * <p>Индексация ({@code scope='knowledge'}, шаг 05-08, I-17): каждая запись знания получает
 * ровно одну строку в {@code vec_embeddings}. Вектор считается <b>до</b>
 * {@code withWriteLock} — вызов модели Ollama это HTTP, и держать на нём единственный
 * writer-коннект нельзя (D-CONCURRENCY); в транзакции выполняется только
 * {@link EmbeddingService#storeKnowledgeEmbedding}. Смысл I-17 сохраняется: знание и его
 * вектор фиксируются атомарно.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeService {

    /** Максимальная длина {@code slug} (DATA_MODEL §3.6). */
    static final int MAX_SLUG_LENGTH = 50;

    private static final int MAX_SLUG_ATTEMPTS = 1000;

    /** Сколько URL максимум попадает в {@code sources} при promotion (FR-A-09). */
    private static final int MAX_SOURCES = 20;

    /** URL в тексте артефакта: до первого пробела/перевода строки. */
    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");

    private final KnowledgeRepository knowledgeRepository;
    private final TopicRepository topicRepository;
    private final ArtifactService artifactService;
    private final EmbeddingService embeddingService;
    private final RemembrancerProperties properties;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    /**
     * Создаёт знание.
     *
     * <p>Валидация: {@code displayName} не пустой; {@code scope} — {@code global} или
     * существующий {@code topic_id}. {@code content} <b>может быть пустым</b>: {@code ""} —
     * легальное состояние «создано, не заполнено» (WF-17: {@code /knowledge add} сразу
     * открывает редактор). Требование непустого содержимого действует только на
     * {@link #updateContent(String, String)}.
     *
     * @param category    категория знания
     * @param scope       область ({@code global} или {@code topic_id}); {@code null}/blank → {@code global}
     * @param displayName отображаемое имя
     * @param content     Markdown, допускается {@code ""}
     * @param reviewAfter дата ревью; {@code null} → {@code now + defaultReviewInterval}
     * @param source      происхождение ({@code user}, {@code template}, …); {@code null} → {@code user}
     * @return вставленная строка
     */
    public KnowledgeRow create(KnowledgeCategory category,
                               String scope,
                               String displayName,
                               String content,
                               Instant reviewAfter,
                               String source) {
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("Имя знания не может быть пустым");
        }
        String display = displayName.trim();
        String resolvedScope = resolveScope(scope);
        String resolvedSource = (source == null || source.isBlank()) ? "user" : source;
        Instant review = reviewAfter != null ? reviewAfter : defaultReviewAfter();
        String body = content == null ? "" : content;
        String slug = uniqueSlug(resolvedScope, display);

        KnowledgeRow row = KnowledgeRow.created(
                category.dbValue(), resolvedScope, display, slug, body, review, resolvedSource);
        float[] vector = embeddingService.embed(indexText(row));

        concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            knowledgeRepository.insert(row);
            embeddingService.storeKnowledgeEmbedding(row.knowledgeId(), vector);
            return null;
        }));
        log.info("Знание создано: id={}, category={}, scope={}, slug={}",
                row.knowledgeId(), row.category(), row.scope(), row.slug());
        return row;
    }

    /**
     * Переносит артефакт в базу знаний (шаг 05-07, FR-A-09, WF-14).
     *
     * <p>Знание наследует область артефакта ({@code topic_id}), имя — из аргумента или
     * заголовка артефакта, {@code source = "artifact:<id>"}, {@code needs_review = true}:
     * перенос текста в курируемую базу — повышение статуса источника, человек должен
     * подтвердить его командой {@code /knowledge verify}.
     *
     * <p>URL, найденные в содержимом артефакта, попадают в {@code sources} (JSON-массив,
     * дедуплицированный, не больше {@value #MAX_SOURCES}); при их отсутствии —
     * {@code null}. Отдельной колонки ссылок у артефактов нет (схема Phase 0), поэтому
     * извлечение идёт регуляркой по тексту — компромисс без миграции.
     *
     * <p>Сам артефакт не изменяется и не удаляется: WF-14 не требует обратной связи.
     *
     * <p>Знание индексируется в {@code vec_embeddings} в той же транзакции (шаг 05-08, I-17).
     *
     * @throws EmptyResultDataAccessException если артефакта нет
     */
    public String promoteFromArtifact(String artifactId, KnowledgeCategory category, String displayName) {
        if (category == null) {
            throw new IllegalArgumentException("Категория знания не может быть пустой");
        }
        ArtifactService.ArtifactDetail artifact = artifactService.findDetail(artifactId)
                .orElseThrow(() -> new EmptyResultDataAccessException("Артефакт не найден: " + artifactId, 1));
        String name = (displayName == null || displayName.isBlank()) ? artifact.title() : displayName.trim();
        String scope = (artifact.topicId() == null || artifact.topicId().isBlank())
                ? KnowledgeRow.SCOPE_GLOBAL
                : artifact.topicId();
        String sources = extractSources(artifact.content());
        String source = "artifact:" + artifactId;

        String resolvedScope = resolveScope(scope);
        String display = name;
        if (display == null || display.isBlank()) {
            throw new IllegalArgumentException("Имя знания не может быть пустым");
        }
        String slug = uniqueSlug(resolvedScope, display);
        KnowledgeRow row = new KnowledgeRow(
                EntityIds.knowledge(),
                category.dbValue(),
                resolvedScope,
                display,
                slug,
                artifact.content(),
                "1",
                sources,
                Instant.now(),
                defaultReviewAfter(),
                null,
                null,
                true,
                source);
        float[] vector = embeddingService.embed(indexText(row));

        concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            knowledgeRepository.insert(row);
            embeddingService.storeKnowledgeEmbedding(row.knowledgeId(), vector);
            return null;
        }));
        log.info("Знание создано из артефакта: id={}, artifactId={}, category={}, scope={}",
                row.knowledgeId(), artifactId, row.category(), row.scope());
        return row.knowledgeId();
    }

    /**
     * Извлекает URL из текста артефакта: дедупликация с сохранением порядка,
     * не больше {@value #MAX_SOURCES}.
     *
     * @return JSON-массив или {@code null}, если URL нет
     */
    static String extractSources(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        Matcher matcher = URL_PATTERN.matcher(content);
        while (matcher.find() && urls.size() < MAX_SOURCES) {
            urls.add(trimTrailingPunctuation(matcher.group()));
        }
        if (urls.isEmpty()) {
            return null;
        }
        StringBuilder json = new StringBuilder("[");
        boolean first = true;
        for (String url : urls) {
            if (!first) {
                json.append(',');
            }
            first = false;
            json.append('"').append(escapeJson(url)).append('"');
        }
        return json.append(']').toString();
    }

    private static String trimTrailingPunctuation(String url) {
        int end = url.length();
        while (end > 0 && ".,;:)\"'>]}".indexOf(url.charAt(end - 1)) >= 0) {
            end--;
        }
        return url.substring(0, end);
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * То же, что {@link #create(KnowledgeCategory, String, String, String, Instant, String)},
     * но возвращает DTO уровня сервиса.
     *
     * <p>Нужен UI: {@code ui} не имеет права видеть {@code storage.KnowledgeRow}
     * (ArchUnit {@code uiDoesNotDependOnStorage}), а команде {@code /knowledge add}
     * нужен идентификатор созданной записи.
     */
    public KnowledgeRef createRef(KnowledgeCategory category,
                                  String scope,
                                  String displayName,
                                  String content,
                                  Instant reviewAfter,
                                  String source) {
        return toRef(create(category, scope, displayName, content, reviewAfter, source));
    }

    /**
     * Полное содержимое знания.
     */
    public Optional<KnowledgeDetail> findDetail(String knowledgeId) {
        return knowledgeRepository.findById(knowledgeId).map(KnowledgeService::toDetail);
    }

    /**
     * Оглавление знаний всех категорий в алфавитном порядке {@code display_name}
     * (без содержимого). Репозиторий сортирует {@code ORDER BY display_name, knowledge_id},
     * поэтому {@code limit} отсекает «хвост» алфавита, а не отбирает последние записи.
     */
    public List<KnowledgeRef> catalog(int limit) {
        List<KnowledgeRow> rows = knowledgeRepository.findAll();
        return toRefs(rows, limit);
    }

    /**
     * Оглавление знаний одной категории в алфавитном порядке {@code display_name}
     * (см. {@link #catalog(int)}).
     */
    public List<KnowledgeRef> catalog(KnowledgeCategory category, int limit) {
        List<KnowledgeRow> rows = knowledgeRepository.findByCategory(category.dbValue());
        return toRefs(rows, limit);
    }

    /**
     * Все знания категории (без содержимого).
     */
    public List<KnowledgeRef> byCategory(KnowledgeCategory category) {
        return knowledgeRepository.findByCategory(category.dbValue()).stream()
                .map(KnowledgeService::toRef)
                .toList();
    }

    /**
     * Знания, требующие ревью: истёкший {@code review_after} или {@code needs_review = 1}
     * (FR-K-10).
     */
    public List<KnowledgeRef> stale(int limit) {
        return knowledgeRepository.findStale(Instant.now(), limit).stream()
                .map(KnowledgeService::toRef)
                .toList();
    }

    /**
     * Обновляет содержимое знания (FR-K-16). {@code review_after} не меняется.
     *
     * @throws IllegalArgumentException если {@code content} пуст — осмысленная правка обязана
     *                                  иметь содержимое
     * @throws EmptyResultDataAccessException если записи нет
     */
    public void updateContent(String knowledgeId, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Содержимое знания не может быть пустым");
        }
        // Теги не входят в правку содержимого: сохраняем существующее значение, иначе
        // UPDATE обнулил бы их (в Phase 5 теги не заполняются, но схема их хранит).
        KnowledgeRow existing = knowledgeRepository.findById(knowledgeId).orElse(null);
        if (existing == null) {
            throw new EmptyResultDataAccessException("Знание не найдено: " + knowledgeId, 1);
        }
        String tags = existing.tags();
        KnowledgeRow updatedRow = withContent(existing, content, tags);
        float[] vector = embeddingService.embed(indexText(updatedRow));
        int updated = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            int rows = knowledgeRepository.updateContent(
                    knowledgeId, content, tags, updatedRow.updated());
            embeddingService.storeKnowledgeEmbedding(knowledgeId, vector);
            return rows;
        }));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Знание не найдено: " + knowledgeId, 1);
        }
        log.info("Содержимое знания обновлено: id={}", knowledgeId);
    }

    /**
     * Отмечает знание проверенным: {@code review_after = now + defaultReviewInterval},
     * {@code needs_review = false} (FR-K-11).
     */
    public void verify(String knowledgeId) {
        Instant reviewAfter = defaultReviewAfter();
        int updated = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status ->
                knowledgeRepository.updateReview(knowledgeId, reviewAfter, false)));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Знание не найдено: " + knowledgeId, 1);
        }
        log.info("Знание проверено: id={}, review_after={}", knowledgeId, reviewAfter);
    }

    /**
     * Откладывает ревью: {@code review_after = now + duration} (FR-K-11).
     */
    public void postpone(String knowledgeId, Duration duration) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("Интервал откладывания должен быть положительным");
        }
        Instant reviewAfter = Instant.now().plus(duration);
        int updated = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status ->
                knowledgeRepository.updateReview(knowledgeId, reviewAfter, false)));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Знание не найдено: " + knowledgeId, 1);
        }
        log.info("Ревью отложено: id={}, review_after={}", knowledgeId, reviewAfter);
    }

    /**
     * Подсказки подкоманд {@code /knowledge} (шаг 05-05; вывод в UI — шаг 05-06).
     */
    public List<String> commandHints() {
        return List.of("add", "self", "tools", "stale", "open", "verify", "postpone", "from", "refresh");
    }

    /**
     * Копия строки с новым содержимым и отметкой времени — для расчёта текста эмбеддинга
     * до открытия транзакции (шаг 05-08).
     */
    static KnowledgeRow withContent(KnowledgeRow row, String content, String tags) {
        return new KnowledgeRow(
                row.knowledgeId(), row.category(), row.scope(), row.displayName(), row.slug(),
                content, row.version(), row.sources(), Instant.now(), row.reviewAfter(),
                row.commitHash(), tags, row.needsReview(), row.source());
    }

    /**
     * Текст знания для эмбеддинга: имя + содержимое.
     *
     * <p>Для знания-каркаса ({@code /knowledge add} создаёт запись с пустым содержимым,
     * WF-17) индексируется только {@code displayName}: {@code "Имя\n\n"} тоже
     * {@code isBlank()}, а {@link EmbeddingService#embed} на таком тексте бросает
     * {@link IllegalArgumentException}. Индексирование по имени держит I-17 буквальным:
     * у каждой строки знания ровно один вектор (шаг 05-08).
     *
     * @param row знание
     * @return непустой текст для эмбеддинга
     */
    static String indexText(KnowledgeRow row) {
        return row.content().isBlank()
                ? row.displayName()
                : row.displayName() + "\n\n" + row.content();
    }

    /**
     * Удаляет знание вместе с его эмбеддингом (шаг 05-08, I-17).
     *
     * <p>Появляется здесь, а не в UI-редакторе: I-17 требует атомарности удаления знания
     * и его вектора, а редактор только вызывает готовый метод.
     *
     * @throws EmptyResultDataAccessException если записи нет
     */
    public void delete(String knowledgeId) {
        int deleted = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            embeddingService.deleteKnowledgeEmbedding(knowledgeId);
            return knowledgeRepository.deleteById(knowledgeId);
        }));
        if (deleted == 0) {
            throw new EmptyResultDataAccessException("Знание не найдено: " + knowledgeId, 1);
        }
        log.info("Знание удалено: id={}", knowledgeId);
    }

    /**
     * Приводит отображаемое имя к {@code slug} (kebab-case, ≤ 50 символов).
     *
     * @throws IllegalArgumentException если после транслитерации не осталось символов
     *                                  {@code [a-z0-9]} (имя из эмодзи/пунктуации)
     */
    public static String slugFor(String displayName) {
        try {
            String kebab = TopicIds.kebab(displayName);
            return kebab.length() <= MAX_SLUG_LENGTH ? kebab : kebab.substring(0, MAX_SLUG_LENGTH);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Имя знания не содержит символов, пригодных для slug: " + displayName, e);
        }
    }

    /**
     * Разбирает интервал вида {@code 1y|6m|3m|1m|1w} (FR-K-11).
     *
     * <p>Допустимые суффиксы ровно те, что перечисляет требование: {@code y} — 365 дней,
     * {@code m} — 30 дней, {@code w} — 7 дней. {@code h}/{@code d} и прочие →
     * {@link IllegalArgumentException} (D-FAIL-FAST).
     */
    public static Duration parseInterval(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Интервал не может быть пустым");
        }
        String trimmed = value.trim().toLowerCase(java.util.Locale.ROOT);
        char suffix = trimmed.charAt(trimmed.length() - 1);
        String digits = trimmed.substring(0, trimmed.length() - 1);
        long amount;
        try {
            amount = Long.parseLong(digits);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Некорректный интервал: " + value, e);
        }
        if (amount <= 0) {
            throw new IllegalArgumentException("Интервал должен быть положительным: " + value);
        }
        return switch (suffix) {
            case 'y' -> Duration.ofDays(amount * 365);
            case 'm' -> Duration.ofDays(amount * 30);
            case 'w' -> Duration.ofDays(amount * 7);
            default -> throw new IllegalArgumentException("Неподдерживаемый интервал: " + value);
        };
    }

    private Instant defaultReviewAfter() {
        return Instant.now().plus(parseInterval(properties.knowledge().defaultReviewInterval()));
    }

    private String resolveScope(String scope) {
        if (scope == null || scope.isBlank() || KnowledgeRow.SCOPE_GLOBAL.equals(scope.trim())) {
            return KnowledgeRow.SCOPE_GLOBAL;
        }
        String topicId = scope.trim();
        if (topicRepository.findById(topicId).isEmpty()) {
            throw new IllegalArgumentException("Тема не найдена: " + topicId);
        }
        return topicId;
    }

    private String uniqueSlug(String scope, String displayName) {
        String base = slugFor(displayName);
        if (knowledgeRepository.findBySlug(scope, base).isEmpty()) {
            return base;
        }
        for (int n = 2; n < MAX_SLUG_ATTEMPTS; n++) {
            String suffix = "-" + n;
            String candidate = truncateForSuffix(base, MAX_SLUG_LENGTH - suffix.length()) + suffix;
            if (knowledgeRepository.findBySlug(scope, candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Не удалось подобрать уникальный slug для: " + displayName);
    }

    private static String truncateForSuffix(String base, int maxLength) {
        if (base.length() <= maxLength) {
            return base;
        }
        String truncated = base.substring(0, Math.max(0, maxLength));
        int end = truncated.length();
        while (end > 0 && truncated.charAt(end - 1) == '-') {
            end--;
        }
        return truncated.substring(0, end);
    }

    private static List<KnowledgeRef> toRefs(List<KnowledgeRow> rows, int limit) {
        List<KnowledgeRef> refs = rows.stream().map(KnowledgeService::toRef).toList();
        if (limit > 0 && refs.size() > limit) {
            log.debug("Оглавление знаний ограничено {} из {}", limit, refs.size());
            return refs.subList(0, limit);
        }
        return refs;
    }

    private static KnowledgeRef toRef(KnowledgeRow row) {
        return new KnowledgeRef(
                row.knowledgeId(),
                KnowledgeCategory.fromDb(row.category()),
                row.scope(),
                row.displayName(),
                row.reviewAfter(),
                row.needsReview());
    }

    private static KnowledgeDetail toDetail(KnowledgeRow row) {
        return new KnowledgeDetail(
                row.knowledgeId(),
                KnowledgeCategory.fromDb(row.category()),
                row.scope(),
                row.displayName(),
                row.content(),
                row.updated(),
                row.reviewAfter(),
                row.needsReview());
    }

    /**
     * Пункт оглавления — без содержимого (WF-18: в контекст идёт только оглавление).
     */
    public record KnowledgeRef(
            String knowledgeId,
            KnowledgeCategory category,
            String scope,
            String displayName,
            Instant reviewAfter,
            boolean needsReview
    ) {
    }

    /**
     * Полное знание — содержимое отдаётся по запросу.
     */
    public record KnowledgeDetail(
            String knowledgeId,
            KnowledgeCategory category,
            String scope,
            String displayName,
            String content,
            Instant updated,
            Instant reviewAfter,
            boolean needsReview
    ) {
    }
}
