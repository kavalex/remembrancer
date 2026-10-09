-- =========================================================================
-- V1__init.sql — первичная схема Remembrancer (шаг 00-04)
-- Источник: DATA_MODEL.md §3.1–§3.18, §11.
--
-- Все таблицы, включая SPRING_AI_CHAT_MEMORY (chat_memory), создаются Flyway
-- (D-FLYWAY-CHAT-MEMORY). Spring AI — initialize-schema=never.
-- vec_embeddings создаётся здесь же: SqliteDataSource (00-03) загружает vec0
-- в каждое соединение, поэтому Flyway видит расширение (D-SQLITE-VEC-EXTENSION).
-- Схема vec0 зафиксирована (768, cosine); изменение — только DROP/CREATE
-- (D-VEC0-ALTER-DESTRUCTIVE).
-- =========================================================================

-- ------------------------------------------------------------------------
-- §3.5 topics (создаётся первой: цель FK из sessions/summaries/artifacts/
-- calendar_events)
-- ------------------------------------------------------------------------
CREATE TABLE topics (
    topic_id     TEXT PRIMARY KEY,
    display_name TEXT NOT NULL,
    description  TEXT,
    created      TEXT NOT NULL,
    status       TEXT NOT NULL,
    embedding    BLOB,
    CHECK (status IN ('active','archived'))
);

-- ------------------------------------------------------------------------
-- §3.2 sessions (end_reason nullable + CHECK, I-1, I-2)
-- ------------------------------------------------------------------------
CREATE TABLE sessions (
    session_id    TEXT PRIMARY KEY,
    started_at    TEXT NOT NULL,
    ended_at      TEXT,
    topic_id      TEXT REFERENCES topics(topic_id),
    model         TEXT NOT NULL,
    message_count INTEGER NOT NULL DEFAULT 0,
    end_reason    TEXT,
    archive_path  TEXT,
    processed     INTEGER NOT NULL DEFAULT 0,
    CHECK ((ended_at IS NULL) = (end_reason IS NULL)),
    CHECK (end_reason IS NULL OR end_reason IN ('user_command','timeout','crash','shutdown')),
    CHECK (processed IN (0, 1))
);
CREATE INDEX idx_sessions_started ON sessions(started_at DESC);
CREATE INDEX idx_sessions_topic ON sessions(topic_id);

-- ------------------------------------------------------------------------
-- §3.1 messages
-- ------------------------------------------------------------------------
CREATE TABLE messages (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id TEXT NOT NULL,
    role       TEXT NOT NULL,
    content    TEXT NOT NULL,
    ts         TEXT NOT NULL,
    CHECK (role IN ('user', 'assistant'))
);
CREATE INDEX idx_messages_session_ts ON messages(session_id, ts);
CREATE INDEX idx_messages_role ON messages(role);

-- ------------------------------------------------------------------------
-- §3.3 summaries (revision, content_hash, частичный уникальный индекс I-11,
-- CHECK I-6, I-12)
-- ------------------------------------------------------------------------
CREATE TABLE summaries (
    summary_id     TEXT PRIMARY KEY,
    session_id     TEXT,
    topic_id       TEXT REFERENCES topics(topic_id),
    level          TEXT NOT NULL,
    status         TEXT NOT NULL,
    revision       INTEGER NOT NULL DEFAULT 1,
    content_hash   TEXT,
    created        TEXT NOT NULL,
    model          TEXT NOT NULL,
    content        TEXT NOT NULL,
    contradicts    TEXT,
    supersedes     TEXT,
    superseded_by  TEXT,
    source_archives TEXT,
    source_summaries TEXT,
    tags           TEXT,
    CHECK (level IN ('L1','L2','L3')),
    CHECK (status IN ('saved','on_clarification')),
    CHECK (revision >= 1),
    CHECK (level != 'L3' OR session_id IS NULL)
);
CREATE INDEX idx_summaries_topic ON summaries(topic_id, level, created DESC);
CREATE INDEX idx_summaries_status ON summaries(status);
CREATE UNIQUE INDEX idx_summaries_one_l3_per_topic
    ON summaries(topic_id)
    WHERE level = 'L3' AND topic_id IS NOT NULL;

-- ------------------------------------------------------------------------
-- §3.4 summaries_fts (FTS5 external content) + триггеры (I-18)
-- ------------------------------------------------------------------------
CREATE VIRTUAL TABLE summaries_fts USING fts5(
  summary_id UNINDEXED,
  content,
  content='summaries',
  content_rowid='rowid'
);

CREATE TRIGGER summaries_ai AFTER INSERT ON summaries BEGIN
  INSERT INTO summaries_fts(rowid, summary_id, content)
  VALUES (new.rowid, new.summary_id, new.content);
END;

CREATE TRIGGER summaries_ad AFTER DELETE ON summaries BEGIN
  INSERT INTO summaries_fts(summaries_fts, rowid, summary_id, content)
  VALUES ('delete', old.rowid, old.summary_id, old.content);
END;

CREATE TRIGGER summaries_au AFTER UPDATE ON summaries BEGIN
  INSERT INTO summaries_fts(summaries_fts, rowid, summary_id, content)
  VALUES ('delete', old.rowid, old.summary_id, old.content);
  INSERT INTO summaries_fts(rowid, summary_id, content)
  VALUES (new.rowid, new.summary_id, new.content);
END;

-- ------------------------------------------------------------------------
-- §3.6 knowledge (commit_hash nullable + CHECK, I-8; без verified_at)
-- ------------------------------------------------------------------------
CREATE TABLE knowledge (
    knowledge_id  TEXT PRIMARY KEY,
    category      TEXT NOT NULL,
    scope         TEXT NOT NULL,
    display_name  TEXT NOT NULL,
    slug          TEXT NOT NULL,
    content       TEXT NOT NULL,
    version       TEXT,
    sources       TEXT,
    updated       TEXT NOT NULL,
    review_after  TEXT,
    commit_hash   TEXT,
    tags          TEXT,
    needs_review  INTEGER NOT NULL DEFAULT 0,
    source        TEXT,
    CHECK (category IN ('self','tool','repo','general')),
    CHECK (needs_review IN (0, 1)),
    CHECK (commit_hash IS NULL OR category = 'self')
);
CREATE INDEX idx_knowledge_category ON knowledge(category);
CREATE INDEX idx_knowledge_scope ON knowledge(scope);
CREATE INDEX idx_knowledge_review_after ON knowledge(review_after);

-- ------------------------------------------------------------------------
-- §3.7 artifacts
-- ------------------------------------------------------------------------
CREATE TABLE artifacts (
    artifact_id TEXT PRIMARY KEY,
    topic_id    TEXT REFERENCES topics(topic_id),
    type        TEXT NOT NULL,
    title       TEXT NOT NULL,
    content     TEXT NOT NULL,
    source      TEXT,
    tags        TEXT,
    created     TEXT NOT NULL,
    updated     TEXT NOT NULL,
    CHECK (type IN ('note','excerpt','search_result','draft')),
    CHECK (source IS NULL OR source IN ('user','web_search','dialog'))
);
CREATE INDEX idx_artifacts_topic ON artifacts(topic_id, created DESC);

-- ------------------------------------------------------------------------
-- §3.8 soul (single-row, I-3) + §3.9 user_profile (single-row, I-3)
-- ------------------------------------------------------------------------
CREATE TABLE soul (
    id      INTEGER PRIMARY KEY,
    content TEXT NOT NULL,
    version INTEGER NOT NULL,
    updated TEXT NOT NULL,
    CHECK (id = 1),
    CHECK (version >= 1)
);

CREATE TABLE user_profile (
    id      INTEGER PRIMARY KEY,
    content TEXT NOT NULL,
    updated TEXT NOT NULL,
    CHECK (id = 1)
);

-- ------------------------------------------------------------------------
-- §3.13 reflection_runs (до soul_proposals/pending_briefs — цель FK)
-- ------------------------------------------------------------------------
CREATE TABLE reflection_runs (
    run_id                      TEXT PRIMARY KEY,
    started_at                  TEXT NOT NULL,
    ended_at                    TEXT,
    depth                       TEXT,
    topics_processed            TEXT,
    summaries_checked           INTEGER,
    contradictions_found        INTEGER,
    cross_topic_pairs_checked   INTEGER,
    cross_topic_contradictions  INTEGER,
    l3_generated                INTEGER,
    l3_history                  TEXT,
    user_profile_updated        INTEGER,
    soul_proposals_created      INTEGER,
    knowledge_reviews_due       INTEGER,
    knowledge_self_stale        INTEGER,
    resolutions                 TEXT,
    failed_reason               TEXT,
    status                      TEXT,
    CHECK (depth IS NULL OR depth IN ('L1','L2','L3')),
    CHECK (status IS NULL OR status IN ('completed','partial','failed')),
    CHECK (user_profile_updated IS NULL OR user_profile_updated IN (0, 1))
);

-- ------------------------------------------------------------------------
-- §3.10 soul_proposals
-- ------------------------------------------------------------------------
CREATE TABLE soul_proposals (
    proposal_id TEXT PRIMARY KEY,
    run_id      TEXT REFERENCES reflection_runs(run_id),
    section     TEXT NOT NULL,
    reason      TEXT NOT NULL,
    current     TEXT NOT NULL,
    proposed    TEXT NOT NULL,
    status      TEXT NOT NULL,
    created_at  TEXT NOT NULL,
    applied_at  TEXT,
    CHECK (section IN ('character','values','style')),
    CHECK (status IN ('pending','accepted','rejected','edited'))
);

-- ------------------------------------------------------------------------
-- §3.11 calendar_events (`end`/`repeat` — зарезервированные слова, в кавычках)
-- ------------------------------------------------------------------------
CREATE TABLE calendar_events (
    event_id         TEXT PRIMARY KEY,
    title            TEXT NOT NULL,
    description      TEXT,
    "start"          TEXT NOT NULL,
    "end"            TEXT,
    all_day          INTEGER NOT NULL,
    reminder_minutes INTEGER,
    last_reminder_at TEXT,
    "repeat"         TEXT,
    repeat_until     TEXT,
    topic_id         TEXT REFERENCES topics(topic_id),
    created          TEXT NOT NULL,
    CHECK (all_day IN (0, 1)),
    CHECK ("repeat" IS NULL OR "repeat" IN ('daily','weekly','monthly','yearly')),
    CHECK ("end" IS NULL OR "end" >= "start"),
    CHECK (repeat_until IS NULL OR repeat_until >= "start")
);
CREATE INDEX idx_calendar_start ON calendar_events("start");

-- ------------------------------------------------------------------------
-- §3.12 pending_briefs
-- ------------------------------------------------------------------------
CREATE TABLE pending_briefs (
    brief_id             TEXT PRIMARY KEY,
    created_at           TEXT NOT NULL,
    run_id               TEXT REFERENCES reflection_runs(run_id),
    summaries_checked    INTEGER NOT NULL,
    contradictions_found INTEGER NOT NULL,
    l3_generated         INTEGER NOT NULL,
    soul_proposals_count INTEGER NOT NULL,
    deferred             INTEGER NOT NULL DEFAULT 0,
    deferred_at          TEXT,
    failed_reason        TEXT,
    contradictions       TEXT,
    reviews              TEXT,
    self_stale           TEXT,
    CHECK (deferred IN (0, 1))
);

-- ------------------------------------------------------------------------
-- §3.14 pending_operations (attempts ∈ [1,4], I-4; без типа dialog)
-- ------------------------------------------------------------------------
CREATE TABLE pending_operations (
    id           TEXT PRIMARY KEY,
    type         TEXT NOT NULL,
    session_id   TEXT,
    payload      TEXT,
    created_at   TEXT NOT NULL,
    attempts     INTEGER NOT NULL DEFAULT 1,
    last_attempt TEXT,
    last_error   TEXT,
    next_retry   TEXT,
    status       TEXT NOT NULL,
    CHECK (type IN ('summarize','reflect','l3','restore','reminder','regenerate')),
    CHECK (attempts >= 1 AND attempts <= 4),
    CHECK (status IN ('pending','running','failed','cancelled'))
);
CREATE INDEX idx_pending_status_next ON pending_operations(status, next_retry);

-- ------------------------------------------------------------------------
-- §3.15 processing (single-row, I-3, I-9)
-- ------------------------------------------------------------------------
CREATE TABLE processing (
    id         INTEGER PRIMARY KEY,
    active     INTEGER NOT NULL,
    session_id TEXT,
    step       TEXT NOT NULL,
    started_at TEXT NOT NULL,
    pid        INTEGER,
    CHECK (id = 1),
    CHECK (active IN (0, 1)),
    CHECK (step IN ('archive','analyze','summarize','persist','cleanup',
                    'reflect-L1','reflect-L2','reflect-L3',
                    'reflect-user','reflect-soul','reflect-knowledge'))
);

-- ------------------------------------------------------------------------
-- §3.16 SPRING_AI_CHAT_MEMORY (chat_memory) — точная DDL Spring AI 2.0.1
-- (schema-sqlite.sql, D-CHAT-MEMORY-SCHEMA-LOCK). Только реплики (I-15).
-- ------------------------------------------------------------------------
CREATE TABLE SPRING_AI_CHAT_MEMORY (
    conversation_id TEXT NOT NULL,
    content         TEXT NOT NULL,
    type            TEXT NOT NULL,
    timestamp       INTEGER NOT NULL,
    sequence_id     INTEGER NOT NULL,
    CHECK (type IN ('USER', 'ASSISTANT', 'SYSTEM', 'TOOL'))
);
CREATE INDEX SPRING_AI_CHAT_MEMORY_CONVERSATION_ID_TIMESTAMP_IDX
    ON SPRING_AI_CHAT_MEMORY(conversation_id, timestamp);
CREATE INDEX SPRING_AI_CHAT_MEMORY_CONVERSATION_ID_SEQUENCE_ID_IDX
    ON SPRING_AI_CHAT_MEMORY(conversation_id, sequence_id);

-- ------------------------------------------------------------------------
-- §3.17 schema_version (наша точка чтения версии; историю ведёт Flyway)
-- ------------------------------------------------------------------------
CREATE TABLE schema_version (
    version    INTEGER PRIMARY KEY,
    applied_at TEXT NOT NULL
);

-- ------------------------------------------------------------------------
-- §3.18 vec_embeddings (vec0, 768, cosine; metadata columns)
-- ------------------------------------------------------------------------
CREATE VIRTUAL TABLE vec_embeddings USING vec0(
  vector float[768] distance_metric=cosine,
  +scope TEXT NOT NULL,
  +entity_id TEXT NOT NULL,
  +model TEXT NOT NULL,
  +updated_at TEXT NOT NULL
);

-- ------------------------------------------------------------------------
-- Seed-строки soul (id=1) и user_profile (id=1) — D-FLYWAY-CHAT-MEMORY,
-- D-ALL-IN-SQLITE. Pre-flight (00-06) только проверяет наличие и восстанавливает
-- при внешнем удалении (D-F6).
-- ------------------------------------------------------------------------
INSERT INTO soul (id, content, version, updated) VALUES (
    1,
    '## Характер
- Внимательный и спокойный помощник.
- Опирается на факты, не додумывает.

## Ценности
- Точность и честность важнее скорости.
- Уважение к пользователю и его времени.

## Стиль
- Кратко, по делу, на языке пользователя.',
    1,
    '2026-01-01T00:00:00Z'
);

INSERT INTO user_profile (id, content, updated) VALUES (
    1,
    '## Интересы
- (пока не определено)

## Стиль общения
- (пока не определено)

## Эмоциональный фон
- (пока не определено)

## Открытые предпочтения
- (пока не определено)',
    '2026-01-01T00:00:00Z'
);
