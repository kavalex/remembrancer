package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Чтение профиля пользователя и души (шаг 05-05, FR-K-13, D-D1).
 *
 * <p>Душа и профиль — одиночные строки ({@code id = 1}, I-3), поэтому API не принимает
 * идентификатор. Методы возвращают {@link Optional}: строка может отсутствовать в
 * тестовой или повреждённой базе, а {@code @Tool}-обёртки в {@code core/RetrievalService}
 * разворачивают пустое значение в {@code null} (Spring AI не умеет сериализовать
 * {@code Optional} осмысленно).
 *
 * <p>Запись ({@link #updateProfile(String)}, {@link #updateSoul(String)}) появляется
 * в шаге 05-09 — единственная точка правки через {@code EditService}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileService {

    private final ProfileRepository profileRepository;

    /** Содержимое профиля пользователя; пусто, если строки нет. */
    public Optional<String> profileContent() {
        Optional<String> content = profileRepository.findProfile().map(ProfileRepository.Profile::content);
        if (content.isEmpty()) {
            log.debug("profileContent: профиль не найден");
        } else {
            log.debug("profileContent: профиль прочитан ({} символов)", content.get().length());
        }
        return content;
    }

    /** Содержимое души; пусто, если строки нет. */
    public Optional<String> soulContent() {
        Optional<String> content = profileRepository.findSoul().map(ProfileRepository.Soul::content);
        if (content.isEmpty()) {
            log.debug("soulContent: душа не найдена");
        } else {
            log.debug("soulContent: душа прочитана ({} символов)", content.get().length());
        }
        return content;
    }
}
