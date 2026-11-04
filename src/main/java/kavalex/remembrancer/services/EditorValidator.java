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
     * @throws IllegalArgumentException если отсутствует обязательный раздел
     */
    public void validateSoul(String content) {
        requireNonBlank(content, "Душа");
        for (String section : SOUL_SECTIONS) {
            if (!content.contains(section)) {
                throw new IllegalArgumentException(
                        "В душе отсутствует обязательный раздел: " + section);
            }
        }
    }

    /**
     * Проверяет Markdown профиля.
     *
     * @throws IllegalArgumentException если отсутствует раздел {@code ## Интересы}
     */
    public void validateProfile(String content) {
        requireNonBlank(content, "Профиль");
        if (!content.contains(PROFILE_SECTION)) {
            throw new IllegalArgumentException(
                    "В профиле отсутствует обязательный раздел: " + PROFILE_SECTION);
        }
    }

    /**
     * Проверяет Markdown знания.
     *
     * @throws IllegalArgumentException если содержимое пустое
     */
    public void validateKnowledge(String content) {
        requireNonBlank(content, "Знание");
    }

    /**
     * Проверяет Markdown артефакта.
     *
     * @throws IllegalArgumentException если содержимое пустое
     */
    public void validateArtifact(String content) {
        requireNonBlank(content, "Артефакт");
    }

    private static void requireNonBlank(String content, String entity) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException(entity + ": содержимое не может быть пустым");
        }
    }
}
