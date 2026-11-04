package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Наполняет базу знаний при первом запуске и обновляет знания из шаблонов
 * (шаг 05-04, FR-K-01, FR-K-15, FR-K-16, I-33).
 *
 * <p>Шаблоны — Markdown-файлы: первая строка {@code # Имя} задаёт {@code display_name},
 * остальное — {@code content}. Разрешение пути: {@code <workspace>/knowledge/<category>.md},
 * при отсутствии — classpath {@code knowledge-templates/<category>.md}. Отсутствие обоих —
 * {@link IllegalStateException}: шаблон является ресурсом приложения, его пропажа — ошибка
 * упаковки (D-FAIL-FAST).
 *
 * <p>Инициализация идемпотентна (I-33): при непустой таблице ничего не делает. Вставка идёт
 * напрямую через {@link KnowledgeRepository}, а не через {@link KnowledgeService#create} —
 * иначе получился бы вложенный {@code withWriteLock} внутри уже удерживаемого лока.
 *
 * <p>Семантика {@code refresh} в Phase 5 — <b>без сети</b>: перечитываются локальные шаблоны.
 * Проверка {@code sources} по HTTP появится в Phase 11 ({@code 11-02}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeInitializer {

    /** Происхождение строк, созданных из шаблонов. */
    public static final String SOURCE_TEMPLATE = "template";

    private static final List<KnowledgeCategory> TEMPLATE_CATEGORIES =
            List.of(KnowledgeCategory.SELF, KnowledgeCategory.TOOL, KnowledgeCategory.REPO, KnowledgeCategory.GENERAL);

    private static final String CLASS_PATH_PREFIX = "knowledge-templates/";
    private static final String WORKSPACE_SUBDIR = "knowledge";

    private final KnowledgeRepository knowledgeRepository;
    private final EmbeddingService embeddingService;
    private final WorkspaceInitializer workspaceInitializer;
    private final GitCommitReader gitCommitReader;
    private final RemembrancerProperties properties;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    /**
     * Создаёт по одному знанию на категорию, если таблица пуста.
     *
     * @return число вставленных записей ({@code 0}, если знания уже есть)
     */
    public int initializeIfEmpty() {
        // Дешёвая проверка до расчёта векторов: на непустой базе не тратим вызовы модели.
        if (knowledgeRepository.countAll() > 0) {
            log.debug("База знаний не пуста — инициализация пропущена");
            return 0;
        }
        Instant reviewAfter = defaultReviewAfter();
        Optional<String> commit = gitCommitReader.currentCommit();
        // Тексты шаблонов и векторы считаются до лока: вызов Ollama — HTTP,
        // держать на нём единственный writer-коннект нельзя (D-CONCURRENCY, шаг 05-08).
        List<KnowledgeRow> rows = TEMPLATE_CATEGORIES.stream()
                .map(category -> buildRow(category, readTemplate(category), reviewAfter))
                .toList();
        List<float[]> vectors = rows.stream()
                .map(row -> embeddingService.embed(KnowledgeService.indexText(row)))
                .toList();
        return concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            if (knowledgeRepository.countAll() > 0) {
                log.debug("База знаний не пуста — инициализация пропущена");
                return 0;
            }
            for (int i = 0; i < rows.size(); i++) {
                KnowledgeRow row = rows.get(i);
                knowledgeRepository.insert(row);
                embeddingService.storeKnowledgeEmbedding(row.knowledgeId(), vectors.get(i));
                if (KnowledgeCategory.fromDb(row.category()) == KnowledgeCategory.SELF
                        && commit.isPresent()) {
                    knowledgeRepository.updateCommitHash(row.knowledgeId(), commit.get());
                }
            }
            log.info("Инициализация знаний: добавлено {} записей", rows.size());
            return rows.size();
        }));
    }

    /**
     * Пересоздаёт знание {@code self} из шаблона (FR-K-16).
     *
     * <p>{@code review_after} не меняется: обновление шаблона — не ревью.
     *
     * @return число обновлённых/вставленных записей
     */
    public int refreshSelf() {
        return refresh(KnowledgeCategory.SELF);
    }

    /**
     * Перечитывает шаблоны всех категорий.
     *
     * <p>Обновляются только строки с {@code source = 'template'}; строки пользователя
     * ({@code source = 'user'}) и созданные из артефактов ({@code source = 'artifact:<id>'})
     * не трогаются. Если шаблонной строки категории нет вовсе — она создаётся.
     *
     * @return число обновлённых и вставленных записей
     */
    public int refreshTemplates() {
        int updated = 0;
        for (KnowledgeCategory category : TEMPLATE_CATEGORIES) {
            updated += refresh(category);
        }
        log.info("Обновление знаний из шаблонов: {} записей", updated);
        return updated;
    }

    /**
     * Перечитывает шаблон для одной записи ({@code /knowledge refresh <id>}).
     *
     * <p>Работает только для строк с {@code source = 'template'}: их содержимое детерминированно
     * восстанавливается из локального шаблона. Для пользовательских записей и знаний из
     * артефактов единственный источник — {@code sources}, его обход требует HTTP (Phase 11),
     * поэтому метод возвращает {@code false}, и команда отвечает «отложено».
     *
     * <p>{@code review_after} не меняется: обновление шаблона — не ревью (FR-K-16).
     *
     * @return {@code true}, если запись была обновлена из шаблона
     * @throws EmptyResultDataAccessException если записи с таким id нет
     */
    public boolean refreshTemplate(String knowledgeId) {
        KnowledgeRow row = knowledgeRepository.findById(knowledgeId)
                .orElseThrow(() -> new EmptyResultDataAccessException("Знание не найдено: " + knowledgeId, 1));
        if (!SOURCE_TEMPLATE.equals(row.source())) {
            return false;
        }
        KnowledgeCategory category = KnowledgeCategory.fromDb(row.category());
        String body = stripHeading(readTemplate(category));
        KnowledgeRow updated = KnowledgeService.withContent(row, body, row.tags());
        float[] vector = embeddingService.embed(KnowledgeService.indexText(updated));
        Optional<String> commit = gitCommitReader.currentCommit();
        concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            knowledgeRepository.updateContent(knowledgeId, body, row.tags(), updated.updated());
            embeddingService.storeKnowledgeEmbedding(knowledgeId, vector);
            if (category == KnowledgeCategory.SELF) {
                commit.ifPresent(hash -> knowledgeRepository.updateCommitHash(knowledgeId, hash));
            }
            return null;
        }));
        log.info("Знание обновлено из шаблона: id={}, category={}", knowledgeId, category.dbValue());
        return true;
    }

    /**
     * Читает Markdown-шаблон категории.
     *
     * @throws IllegalStateException если шаблон отсутствует и в workspace, и в classpath
     */
    public String readTemplate(KnowledgeCategory category) {        String fileName = templateName(category) + ".md";
        Path workspaceTemplate = workspaceInitializer.getWorkspaceRoot()
                .resolve(WORKSPACE_SUBDIR)
                .resolve(fileName);
        if (Files.isReadable(workspaceTemplate)) {
            try {
                return Files.readString(workspaceTemplate, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("Не удалось прочитать шаблон " + workspaceTemplate, e);
            }
        }
        ClassPathResource resource = new ClassPathResource(CLASS_PATH_PREFIX + fileName);
        if (!resource.exists()) {
            throw new IllegalStateException(
                    "Шаблон знания не найден: " + workspaceTemplate + " или classpath:" + resource.getPath());
        }
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось прочитать шаблон classpath:" + resource.getPath(), e);
        }
    }

    /**
     * Имя файла-шаблона категории. Отличается от {@code dbValue()} только у {@code TOOL}:
     * файл называется {@code tools.md}, а категория в БД — {@code tool}.
     */
    static String templateName(KnowledgeCategory category) {
        return category == KnowledgeCategory.TOOL ? "tools" : category.dbValue();
    }

    private int refresh(KnowledgeCategory category) {
        String template = readTemplate(category);
        String body = stripHeading(template);
        List<KnowledgeRow> templateRows = knowledgeRepository.findBySource(SOURCE_TEMPLATE).stream()
                .filter(row -> SOURCE_TEMPLATE.equals(row.source()))
                .filter(row -> row.category().equals(category.dbValue()))
                .toList();
        KnowledgeRow missingRow = templateRows.isEmpty()
                ? buildRow(category, template, defaultReviewAfter())
                : null;
        KnowledgeRow sample = missingRow != null ? missingRow : KnowledgeService.withContent(
                templateRows.getFirst(), body, templateRows.getFirst().tags());
        float[] vector = embeddingService.embed(KnowledgeService.indexText(sample));
        Optional<String> commit = gitCommitReader.currentCommit();
        return concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            if (missingRow != null) {
                knowledgeRepository.insert(missingRow);
                embeddingService.storeKnowledgeEmbedding(missingRow.knowledgeId(), vector);
                if (category == KnowledgeCategory.SELF && commit.isPresent()) {
                    knowledgeRepository.updateCommitHash(missingRow.knowledgeId(), commit.get());
                }
                return 1;
            }
            for (KnowledgeRow row : templateRows) {
                KnowledgeRow updated = KnowledgeService.withContent(row, body, row.tags());
                knowledgeRepository.updateContent(
                        row.knowledgeId(), body, row.tags(), updated.updated());
                embeddingService.storeKnowledgeEmbedding(row.knowledgeId(), vector);
                if (category == KnowledgeCategory.SELF) {
                    commit.ifPresent(hash -> knowledgeRepository.updateCommitHash(row.knowledgeId(), hash));
                }
            }
            return templateRows.size();
        }));
    }

    private KnowledgeRow buildRow(KnowledgeCategory category, String template, Instant reviewAfter) {
        String displayName = extractDisplayName(template);
        return KnowledgeRow.created(
                category.dbValue(),
                KnowledgeRow.SCOPE_GLOBAL,
                displayName,
                KnowledgeService.slugFor(displayName),
                stripHeading(template),
                reviewAfter,
                SOURCE_TEMPLATE);
    }

    /**
     * Отображаемое имя — первая непустая строка шаблона без ведущих {@code #}.
     */
    static String extractDisplayName(String template) {
        for (String line : template.split("\\R", -1)) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            String name = trimmed.replaceFirst("^#+\\s*", "").strip();
            if (!name.isEmpty()) {
                return name;
            }
        }
        throw new IllegalStateException("Шаблон знания не содержит заголовка");
    }

    /**
     * Содержимое знания — шаблон без строки заголовка.
     */
    static String stripHeading(String template) {
        String[] lines = template.split("\\R", -1);
        int index = 0;
        while (index < lines.length && lines[index].isBlank()) {
            index++;
        }
        if (index < lines.length) {
            index++;
        }
        StringBuilder body = new StringBuilder();
        for (int i = index; i < lines.length; i++) {
            if (body.length() > 0) {
                body.append('\n');
            }
            body.append(lines[i]);
        }
        return body.toString().strip();
    }

    private Instant defaultReviewAfter() {
        return Instant.now().plus(KnowledgeService.parseInterval(
                properties.knowledge().defaultReviewInterval()));
    }
}
