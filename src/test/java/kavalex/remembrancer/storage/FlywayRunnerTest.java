package kavalex.remembrancer.storage;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Юнит-тесты разбора версии схемы (шаг 05-audit-08).
 *
 * <p>Проверяется устойчивость к версионированным подверсиям миграций
 * ({@code V2_1__…}): ранее {@code Integer.parseInt("2.1")} ронял старт уже
 * <em>после</em> успешной миграции.
 */
class FlywayRunnerTest {

    @Test
    void schemaVersion_parsesMajorVersion() {
        assertEquals(1, FlywayRunner.schemaVersion(MigrationVersion.fromVersion("1")));
        assertEquals(2, FlywayRunner.schemaVersion(MigrationVersion.fromVersion("2")));
    }

    @Test
    void schemaVersion_truncatesSubVersionToMajor() {
        assertEquals(2, FlywayRunner.schemaVersion(MigrationVersion.fromVersion("2.1")));
        assertEquals(3, FlywayRunner.schemaVersion(MigrationVersion.fromVersion("3.7.4")));
    }

    @Test
    void schemaVersion_handlesLargeMajor() {
        assertEquals(12, FlywayRunner.schemaVersion(MigrationVersion.fromVersion("12")));
    }
}
