package kavalex.remembrancer.services;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Проверки Markdown-содержимого перед сохранением из редактора (шаг 05-09, FR-EDIT-03).
 *
 * <p>Без состояния и без зависимостей: чистая функция «текст → исключение или ничего».
 * Проверки сознательно минимальны — редактор не должен мешать писать, но обязан не дать
 * сохранить документ, потерявший обязательные разделы: душа и профиль читаются моделью
 * по заголовкам {@code ## …} (DATA_MODEL §3.8), и без них структура ломается.
 *
 * <p>Знание и артефакт проверяются только на непустоту: пустой {@code content} допустим
 * при создании знания ({@code /knowledge add}, шаг 05-06), но бессмыслен при правке.
 *
 * <p>Исключения — {@link ValidationException} с ключом ресурса, а не с текстом
 * (итерация 05-audit-fixup, шаг 03): локализация — обязанность UI-слоя
 * ({@code ui.EditCoordinator}).
 */
@Component
public class EditorValidator {

    /** Обязательные разделы души (DATA_MODEL §3.8). */
    private static final List<String> SOUL_SECTIONS = List.of("## Характер", "## Ценности", "## Стиль");

    /** Минимально обязательный раздел профиля. */
    private static final String PROFILE_SECTION = "## Интересы";

    /**
     * Проверяет Markdown души.
     *
     * @throws ValidationException с ключом {@code edit.validation.soul}
     */
    public void validateSoul(String content) {
        requireNonBlank(content, "edit.validation.soul");
        for (String section : SOUL_SECTIONS) {
            if (!content.contains(section)) {
                throw new ValidationException("edit.validation.soul");
            }
        }
    }

    /**
     * Проверяет Markdown профиля.
     *
     * @throws ValidationException с ключом {@code edit.validation.profile}
     */
    public void validateProfile(String content) {
        requireNonBlank(content, "edit.validation.profile");
        if (!content.contains(PROFILE_SECTION)) {
            throw new ValidationException("edit.validation.profile");
        }
    }

    /**
     * Проверяет Markdown знания.
     *
     * @throws ValidationException с ключом {@code edit.validation.knowledge}
     */
    public void validateKnowledge(String content) {
        requireNonBlank(content, "edit.validation.knowledge");
    }

    /**
     * Проверяет Markdown артефакта.
     *
     * @throws ValidationException с ключом {@code edit.validation.artifact}
     */
    public void validateArtifact(String content) {
        requireNonBlank(content, "edit.validation.artifact");
    }

    private static void requireNonBlank(String content, String messageKey) {
        if (content == null || content.isBlank()) {
            throw new ValidationException(messageKey);
        }
    }
}
