package kavalex.remembrancer.storage;

import java.time.Instant;
import java.util.Optional;

/**
 * Порт доступа к одиночным строкам {@code user_profile} и {@code soul}
 * (шаг 05-05, DATA_MODEL §3.2, I-3).
 *
 * <p>Обе таблицы содержат ровно одну строку с {@code id = 1} (CHECK на уровне схемы),
 * поэтому методы поиска не принимают идентификатор. Запись выполняется сервисами
 * под {@code ConcurrencyGuard} (D-CONCURRENCY); порт лишь транслирует вызовы в JDBC.
 */
public interface ProfileRepository {

    /** Профиль пользователя и время последнего изменения. */
    record Profile(String content, Instant updated) {
    }

    /** Душа: содержимое, версия (монотонно растёт, I-3) и время изменения. */
    record Soul(String content, int version, Instant updated) {
    }

    Optional<Profile> findProfile();

    Optional<Soul> findSoul();

    int updateProfile(String content, Instant updated);

    int updateSoul(String content, int version, Instant updated);
}
