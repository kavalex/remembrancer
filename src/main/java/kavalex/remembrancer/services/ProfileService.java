package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Optional;

/**
 * Чтение и запись профиля пользователя и души (шаг 05-05 чтение, шаг 05-09 запись,
 * FR-K-13, D-D1).
 *
 * <p>Душа и профиль — одиночные строки ({@code id = 1}, I-3), поэтому API не принимает
 * идентификатор. Методы чтения возвращают {@link Optional}: строка может отсутствовать в
 * тестовой или повреждённой базе, а {@code @Tool}-обёртки в {@code core/RetrievalService}
 * разворачивают пустое значение в {@code null} (Spring AI не умеет сериализовать
 * {@code Optional} осмысленно).
 *
 * <p>Запись — под {@link ConcurrencyGuard#withWriteLock} и в одной транзакции
 * ({@link TransactionTemplate}, D-CONCURRENCY). Единственный вызывающий — {@code EditService}
 * (D-EDIT-SERVICE-SUMMARY): других точек правки души и профиля нет.
 *
 * <p>Версия души увеличивается на единицу при каждой правке ({@code version + 1}, I-32):
 * история версий пока не хранится, но счётчик фиксирует факт изменения.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileService {

    private final ProfileRepository profileRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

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

    /**
     * Заменяет содержимое профиля (шаг 05-09).
     *
     * @throws EmptyResultDataAccessException если строки профиля нет
     */
    public void updateProfile(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Профиль не может быть пустым");
        }
        int updated = concurrencyGuard.withWriteLock(() ->
                transactionTemplate.execute(status ->
                        profileRepository.updateProfile(content, Instant.now())));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Профиль не найден", 1);
        }
        log.info("Профиль обновлён: длина={}", content.length());
    }

    /**
     * Заменяет содержимое души; версия увеличивается на единицу (шаг 05-09, I-32).
     *
     * @throws EmptyResultDataAccessException если строки души нет
     */
    public void updateSoul(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Душа не может быть пустой");
        }
        int currentVersion = profileRepository.findSoul()
                .map(ProfileRepository.Soul::version)
                .orElseThrow(() -> new EmptyResultDataAccessException("Душа не найдена", 1));

        int updated = concurrencyGuard.withWriteLock(() ->
                transactionTemplate.execute(status ->
                        profileRepository.updateSoul(content, currentVersion + 1, Instant.now())));
        if (updated == 0) {
            throw new EmptyResultDataAccessException("Душа не найдена", 1);
        }
        log.info("Душа обновлена: версия={} → {}, длина={}",
                currentVersion, currentVersion + 1, content.length());
    }
}
