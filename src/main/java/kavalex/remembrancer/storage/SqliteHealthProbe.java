package kavalex.remembrancer.storage;

import java.util.Set;

/**
 * Порт диагностики хранилища SQLite (шаг 00-06, WORKFLOWS §3 WF-1; проверки версии
 * схемы, seed-строк и состава таблиц — фаза 6, шаг 06-01).
 *
 * <p>Выносит из сервисного слоя единственные SQL-запросы, которые не относятся
 * к доменным данным: проверку соединения и версию расширения {@code vec0}
 * (ENGINEERING §1 — SQL живёт в {@code storage}).
 *
 * <p>Имя намеренно не содержит «pre-flight»: это термин UI-стадии, а порт описывает
 * здоровье хранилища независимо от того, кто его спрашивает.
 *
 * <p><b>Контракт исключений.</b> Методы не возвращают «пустой» результат: недоступность
 * хранилища — это {@link IllegalStateException}. Политику (WARN/FAIL/прерывание старта)
 * выбирает вызывающий слой, поэтому здесь нет Spring-специфичных исключений.
 */
public interface SqliteHealthProbe {

    /**
     * Проверяет соединение и возвращает версию продукта SQLite.
     *
     * @return версия SQLite (например, {@code 3.45.1})
     * @throws IllegalStateException если соединение недоступно или запрос не выполнен
     */
    String productVersion();

    /**
     * Возвращает версию расширения {@code sqlite-vec}.
     *
     * @return версия {@code vec0} (значение {@code vec_version()})
     * @throws IllegalStateException если расширение не загружено или запрос не выполнен
     */
    String vecVersion();

    /**
     * Версия схемы, зафиксированная в таблице {@code schema_version}.
     *
     * @return версия; {@code 0} — таблица пуста или её нет
     */
    int appliedSchemaVersion();

    /**
     * Версия схемы, которую ожидает текущая сборка.
     *
     * <p>Считается по файлам миграций в classpath — то есть по тому, что Flyway
     * обязан применить при старте.
     *
     * @return ожидаемая версия
     */
    int expectedSchemaVersion();

    /**
     * Имена таблиц, существующих в базе.
     *
     * @return множество имён таблиц
     */
    Set<String> tableNames();

    /**
     * Наличие seed-строк {@code soul} ({@code id=1}) и {@code user_profile} ({@code id=1}).
     *
     * @return {@code true}, если обе строки на месте
     */
    boolean seedRowsPresent();

    /**
     * Восстанавливает отсутствующие seed-строки (fallback D-F6).
     *
     * <p>Вызывается только при внешнем удалении строк; штатно seed-строки создаёт
     * миграция {@code V1__init.sql}.
     */
    void restoreSeedRows();
}
