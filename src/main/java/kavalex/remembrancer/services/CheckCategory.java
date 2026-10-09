package kavalex.remembrancer.services;

/**
 * Критичность проверки: CRITICAL блокирует старт, WARNING/INFO — нет.
 */
public enum CheckCategory {
    CRITICAL,
    WARNING,
    INFO
}
