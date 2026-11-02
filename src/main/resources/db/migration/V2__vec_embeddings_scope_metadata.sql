-- ------------------------------------------------------------------------
-- V2: vec_embeddings — scope/entity_id становятся metadata-колонками
-- (шаг 04-00, D-VEC-SCOPE-METADATA, D-VEC0-ALTER-DESTRUCTIVE).
--
-- Причина: auxiliary-колонки (префикс «+») не могут участвовать в WHERE
-- KNN-запроса (документация sqlite-vec: "Cannot appear in the WHERE clause
-- of a KNN query"). Фильтрация по scope в findNearest невозможна, а DELETE
-- по logical key требует предиката по entity_id.
--
-- vec0 не поддерживает ALTER (D-VEC0-ALTER-DESTRUCTIVE), поэтому таблица
-- пересобирается. Векторы ПЕРЕНОСЯТСЯ, а не пересчитываются: окно нарушения
-- I-16 отсутствует.
--
-- NOT NULL/UNIQUE на metadata-колонках vec0 не поддерживает — не ставим.
-- ------------------------------------------------------------------------

CREATE VIRTUAL TABLE vec_embeddings_new USING vec0(
  vector float[768] distance_metric=cosine,
  scope TEXT,
  entity_id TEXT,
  +model TEXT,
  +updated_at TEXT
);

INSERT INTO vec_embeddings_new (vector, scope, entity_id, model, updated_at)
SELECT vector, scope, entity_id, model, updated_at FROM vec_embeddings;

DROP TABLE vec_embeddings;

CREATE VIRTUAL TABLE vec_embeddings USING vec0(
  vector float[768] distance_metric=cosine,
  scope TEXT,
  entity_id TEXT,
  +model TEXT,
  +updated_at TEXT
);

INSERT INTO vec_embeddings (vector, scope, entity_id, model, updated_at)
SELECT vector, scope, entity_id, model, updated_at FROM vec_embeddings_new;

DROP TABLE vec_embeddings_new;
