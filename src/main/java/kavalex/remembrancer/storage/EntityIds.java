package kavalex.remembrancer.storage;

import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Генератор идентификаторов сущностей с префиксом (шаг 05-01, DATA_MODEL §3.6/§3.7).
 *
 * <p>Формат идентификаторов — деталь хранения, поэтому утилита живёт в {@code storage/}
 * рядом с {@link TopicIds}. Длина hex-части — 16 символов, как у
 * {@code SessionService.SESSION_HEX_LENGTH}: 64 бита энтропии достаточно, чтобы коллизия
 * не встречалась на масштабе локальной базы, и не раздувает ключи.
 *
 * <p>Не Spring-бин: класс без состояния, вызов статический.
 */
public final class EntityIds {

    /** Префикс идентификатора артефакта (DATA_MODEL §3.7). */
    private static final String ARTIFACT_PREFIX = "ar-";

    /** Префикс идентификатора знания (DATA_MODEL §3.6). */
    private static final String KNOWLEDGE_PREFIX = "kn-";

    /** Префикс идентификатора отложенной операции (DATA_MODEL §3.14). */
    private static final String PENDING_OPERATION_PREFIX = "po-";

    /** Длина hex-части идентификатора. */
    private static final int HEX_LENGTH = 16;

    private static final SecureRandom RANDOM = new SecureRandom();

    private EntityIds() {
    }

    /** Идентификатор артефакта: {@code ar-<16 hex>}. */
    public static String artifact() {
        return ARTIFACT_PREFIX + hex();
    }

    /** Идентификатор знания: {@code kn-<16 hex>}. */
    public static String knowledge() {
        return KNOWLEDGE_PREFIX + hex();
    }

    /** Идентификатор отложенной операции: {@code po-<16 hex>}. */
    public static String pendingOperation() {
        return PENDING_OPERATION_PREFIX + hex();
    }

    private static String hex() {
        byte[] bytes = new byte[(HEX_LENGTH + 1) / 2];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes).substring(0, HEX_LENGTH);
    }
}
