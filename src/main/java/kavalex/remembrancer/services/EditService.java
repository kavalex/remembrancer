package kavalex.remembrancer.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Единая точка сохранения правок из Markdown-редактора (шаг 05-09, FR-EDIT-01,
 * D-EDIT-SERVICE-SUMMARY).
 *
 * <p>Сервис — <b>маршрутизатор</b>, а не писатель: он валидирует содержимое и вызывает
 * ровно один метод владеющего сервиса. Транзакция, writer-lock и пересчёт эмбеддинга
 * живут там же, где и у остальных операций сущности ({@link ProfileService},
 * {@link KnowledgeService}, {@link ArtifactService}, {@link SummaryService}).
 * Хранилище здесь не используется — иначе появился бы второй путь записи, и
 * инварианты знания/артефакта (I-17) могли бы разойтись. Единственное знание о таблице
 * {@code processing} инкапсулировано в {@link EditingGuard}.
 *
 * <p>Почему не один {@code repository.update(...)} на пять таблиц: у каждой сущности свои
 * правила (версия души, ревизия L3, {@code review_after} знания, эмбеддинг артефакта).
 * Дублировать их здесь значило бы поддерживать две реализации одного инварианта.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EditService {

    private final EditingGuard editingGuard;
    private final ProfileService profileService;
    private final KnowledgeService knowledgeService;
    private final ArtifactService artifactService;
    private final SummaryService summaryService;
    private final EditorValidator validator;

    /**
     * Загружает текущее содержимое сущности для редактора.
     *
     * <p>{@code entityId} игнорируется для {@link EditEntity#SOUL} и {@link EditEntity#PROFILE}:
     * это одиночные строки ({@code id = 1}, I-3).
     *
     * @return содержимое или {@link Optional#empty()}, если записи нет
     */
    public Optional<String> load(EditEntity entity, String entityId) {
        return switch (entity) {
            case SOUL -> profileService.soulContent();
            case PROFILE -> profileService.profileContent();
            case KNOWLEDGE -> {
                requireId(entity, entityId);
                yield knowledgeService.findDetail(entityId).map(KnowledgeService.KnowledgeDetail::content);
            }
            case ARTIFACT -> {
                requireId(entity, entityId);
                yield artifactService.findDetail(entityId).map(ArtifactService.ArtifactDetail::content);
            }
            case SUMMARY -> {
                requireId(entity, entityId);
                yield summaryService.findDetail(entityId).map(SummaryDetail::content);
            }
        };
    }

    /**
     * Сохраняет правку.
     *
     * @throws IllegalArgumentException        если содержимое не прошло валидацию или не указан id
     * @throws EmptyResultDataAccessException  если записи нет
     */
    public void save(EditEntity entity, String entityId, String content) {
        switch (entity) {
            case SOUL -> {
                validator.validateSoul(content);
                profileService.updateSoul(content);
            }
            case PROFILE -> {
                validator.validateProfile(content);
                profileService.updateProfile(content);
            }
            case KNOWLEDGE -> {
                requireId(entity, entityId);
                validator.validateKnowledge(content);
                knowledgeService.updateContent(entityId, content);
            }
            case ARTIFACT -> {
                requireId(entity, entityId);
                validator.validateArtifact(content);
                artifactService.updateContent(entityId, content);
            }
            case SUMMARY -> {
                requireId(entity, entityId);
                requireNonBlank(content);
                summaryService.applyEdit(entityId, content);
            }
        }
        log.info("Правка сохранена: entity={}, entityId={}", entity, entityId);
    }

    /**
     * Заблокирована ли правка прямо сейчас (I-23).
     *
     * <p>Править нельзя, пока идёт завершение сессии: архив, суммаризация или запись
     * результатов держат writer-lock и меняют те же таблицы. Рефлексия не блокирует —
     * она не удерживает лок на всё время работы (D-REFLECTION-NON-BLOCKING-UI).
     *
     * <p>Значение {@code persist} сегодня не выставляется, но проверяется: инвариант I-23
     * называет его явно.
     */
    public boolean isEditingBlocked() {
        return editingGuard.isBlocked();
    }

    private static void requireId(EditEntity entity, String entityId) {
        if (entityId == null || entityId.isBlank()) {
            throw new IllegalArgumentException(
                    "Не указан идентификатор для правки сущности " + entity);
        }
    }

    private static void requireNonBlank(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Содержимое саммари не может быть пустым");
        }
    }
}
