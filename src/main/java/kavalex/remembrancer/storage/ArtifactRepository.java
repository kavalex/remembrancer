package kavalex.remembrancer.storage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Порт записи/чтения артефактов (шаг 05-01, FR-A-01..06).
 *
 * <p>Контракт отделён от JDBC-реализации ({@link JdbcArtifactRepository}), чтобы
 * {@code services} и {@code core} зависели от порта, а не от драйвера
 * (ENGINEERING §1, ports &amp; adapters).
 */
public interface ArtifactRepository {

    /** Вставляет артефакт (9 колонок). */
    void insert(ArtifactRow artifact);

    /**
     * Возвращает артефакт по идентификатору.
     *
     * @return {@code Optional.empty()}, если записи нет
     */
    Optional<ArtifactRow> findById(String artifactId);

    /**
     * Артефакты темы по убыванию {@code created}.
     *
     * @param topicId идентификатор темы
     * @param limit   максимальное число записей (должно быть &gt; 0)
     */
    List<ArtifactRow> findByTopic(String topicId, int limit);

    /**
     * Последние артефакты по убыванию {@code created}.
     *
     * @param limit максимальное число записей (должно быть &gt; 0)
     */
    List<ArtifactRow> findRecent(int limit);

    /**
     * Удаляет артефакт.
     *
     * @return число удалённых строк ({@code 0} — записи не было)
     */
    int deleteById(String artifactId);

    /**
     * Обновляет содержимое артефакта (шаг 05-09, FR-EDIT-05).
     *
     * @return число изменённых строк ({@code 0} — записи нет)
     */
    int updateContent(String artifactId, String content, Instant updated);

    /**
     * Меняет привязку артефакта к теме.
     *
     * @param topicId новый {@code topic_id}; {@code null} — «без темы»
     * @return число изменённых строк ({@code 0} — записи не было)
     */
    int updateTopicId(String artifactId, String topicId);

    /**
     * Число артефактов (шаг 05-02, диагностика покрытия индекса).
     *
     * <p>Читает writer-шаблоном: вызывается внутри транзакции бэкфилла
     * (D-READ-POOL-JDBCTEMPLATE).
     */
    long countAll();

    /**
     * Артефакты без строки в {@code vec_embeddings} (шаг 05-02, бэкфилл).
     *
     * <p>Определяется через {@code NOT EXISTS} по {@code vec_embeddings}
     * ({@code scope='artifact'}, {@code entity_id = artifact_id}).
     */
    List<ArtifactRow> findWithoutEmbedding();

    /**
     * Артефакты по списку идентификаторов (шаг 05-02, пакетная загрузка канала поиска).
     *
     * <p>Отсутствующие идентификаторы просто не попадают в результат — вызывающая сторона
     * не должна рассчитывать на длину, равную {@code ids.size()}.
     *
     * @param ids идентификаторы артефактов; пустой список → пустой результат
     */
    List<ArtifactRow> findByIds(List<String> ids);
}
