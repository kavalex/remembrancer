package kavalex.remembrancer.storage;

import java.util.List;
import java.util.Optional;

/**
 * Порт тем (шаг 03-04, DATA_MODEL §3.1, FR-G-06).
 *
 * <p>Таблица {@code topics} создана Flyway в Phase 0 — схему не меняем, только подключаем
 * репозиторий. Интерфейс отделён от JDBC-реализации по конвенции остальных репозиториев
 * проекта (ENGINEERING §1, ports &amp; adapters).
 */
public interface TopicRepository {

    /**
     * Активные темы в алфавитном порядке отображаемого имени.
     *
     * <p>Источник кандидатов для greeting-router ({@code DecisionService.choose}, 03-05)
     * и дерева тем в UI (03-07).
     */
    List<TopicRow> findActive();

    /**
     * Тема по идентификатору — независимо от статуса.
     *
     * @return {@code Optional.empty()}, если темы нет
     */
    Optional<TopicRow> findById(String topicId);

    /**
     * Вставляет тему. Идентификатор задаёт вызывающий код (дефолтные темы — из конфигурации,
     * «Создать новую» — через {@link TopicIds#kebab(String)}).
     *
     * @throws org.springframework.dao.DuplicateKeyException если {@code topic_id} уже занят
     */
    void insert(TopicRow row);

    /**
     * Вставляет тему, если идентификатор свободен; иначе возвращает уже существующую.
     *
     * <p><b>Зачем отдельный метод (05-audit-47).</b> Сценарий «пользователь ввёл имя темы»
     * идемпотентен по {@code topic_id}: второе «Работа» должно привязать ту же тему, а не
     * создать вторую. Проверка «есть или нет» + вставка — это два обращения к БД, причём
     * проверку нельзя делать через read-пул внутри writer-транзакции
     * (D-READ-POOL-JDBCTEMPLATE). Атомарный statement снимает и вопрос пула, и вопрос гонки.
     *
     * <p>Контракт тотальный: вызывающему всегда нужна строка, которая <em>оказалась</em>
     * в БД (её {@code displayName} показывается в UI), поэтому различать «вставил я» и
     * «уже было» на уровне порта не нужно.
     *
     * @param row тема для вставки
     * @return строка, которая находится в БД после вызова: вставленная {@code row} либо
     *         существующая с тем же {@code topic_id} (тогда её {@code displayName}
     *         может отличаться от переданного)
     */
    TopicRow insertIfAbsent(TopicRow row);

    /**
     * Меняет статус темы ({@code active | archived}).
     *
     * @throws org.springframework.dao.EmptyResultDataAccessException если темы нет;
     *         это деталь адаптера — сервисный слой переводит её в доменный {@code NotFoundException}
     */
    void updateStatus(String topicId, String status);

    /**
     * Кэш эмбеддинга темы для retrieval (Phase 4). Здесь только хранение и round-trip.
     */
    void updateEmbedding(String topicId, byte[] embedding);

    /**
     * Читает кэш эмбеддинга темы.
     *
     * @return {@code Optional.empty()}, если эмбеддинг ещё не вычислен
     */
    Optional<byte[]> findEmbedding(String topicId);

    /**
     * Общее число тем (любые статусы) — условие seeding'а «таблица пуста» (FR-G-06).
     *
     * <p>{@code long} — единый тип счётчика во всех портах (05-audit-28).
     */
    long countAll();
}