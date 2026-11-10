package kavalex.remembrancer.services;

/**
 * Доменная ошибка «запрошенной записи нет» (05-audit-14, ENGINEERING §1).
 *
 * <p>Заменяет {@code org.springframework.dao.EmptyResultDataAccessException} в сервисном слое:
 * «не найдено» — это доменное понятие, а не деталь доступа к данным. До исправления UI-слой
 * ловил Spring-DAO-тип, то есть зависел от технологии хранения (смена JDBC → JPA → in-memory
 * сломала бы семантику экранов).
 *
 * <p>Границы: {@code Jdbc*Repository} по-прежнему могут получить
 * {@code EmptyResultDataAccessException} от {@code JdbcTemplate}, но преобразование в
 * {@link NotFoundException} выполняется на границе порта/сервиса — наружу виден только доменный тип.
 *
 * <p>Наследуется от {@link RuntimeException}, а не от {@code IllegalArgumentException}:
 * отсутствие записи — не ошибка ввода пользователя, и смешивать их в одном {@code catch} нельзя.
 */
public class NotFoundException extends RuntimeException {

    /**
     * @param message человекочитаемое описание (для логов, не для локализованного UI)
     */
    public NotFoundException(String message) {
        super(message);
    }
}
