# Remembrancer

**A local-first desktop assistant with long-term memory.** It keeps your conversations, summarizes them by topic, maintains a curated knowledge base, and runs entirely on your own machine — no cloud, no API keys, no subscription.

> 🇷🇺 **Русская версия (полная):** [docs/README.md](docs/README.md)

`Java 25` · `Spring Boot 4` · `Spring AI` · `JavaFX` · `SQLite (FTS5 + sqlite-vec)` · `Flyway` · `Ollama`

**No cloud · no API keys · no Docker · no browser · no Python/Node runtime**

> **Status: in development.** The MVP is planned as phases 0–20; **phases 0–6 are done**. Every capability below is marked ✅ (works today) or ⬜ (planned — phase number in brackets). Current state: **745 automated tests in 93 test classes, 0 failures**.

---

## The problem

Chat assistants forget. You re-explain the same architecture every morning, and nothing of it survives the session.

Remembrancer keeps a durable, *curated* memory instead of a scrollback:

- every finished session is archived and **summarized into a topic**;
- topics carry a **vector + full-text index**, so recall works by meaning, not by keyword;
- what you learn becomes a **knowledge entry** with its own review date — not a note you will never look at again;
- the assistant's own character ("soul") changes **only with your explicit consent**.

---

## What it does

| Capability | Status |
|---|---|
| Chat with an LLM that remembers what you discussed months ago | ✅ phases 0–2 |
| Automatic per-topic summaries after each session | ✅ phase 2 |
| Curated knowledge base: documents, repositories, notes about itself | ✅ phase 5 |
| Research artifacts — notes, excerpts, drafts, kept apart from summaries | ✅ phase 5 |
| Promote an artifact to a knowledge entry in one command | ✅ phase 5 |
| Built-in Markdown editor for soul, profile, knowledge and artifacts | ✅ phase 5 |
| Semantic search over summaries and knowledge (RRF fusion: FTS5 + vector) | ✅ phase 4 |
| Multilingual UI (English / Russian) | ✅ scaffold phase 0, full UI phase 14 |
| Everything in SQLite, with full-text and vector search | ✅ phases 0, 4 |
| Deferred-operation queue with retry/backoff and idempotency | ✅ phase 6 |
| Backup and two-phase restore of the whole profile (checksummed, manifest) | ✅ phase 6+ |
| Nightly reflection: find contradictions, L2 (across topics), L3 (reviews) | ⬜ phase 7 |
| Morning brief: what was checked, what conflicts, what needs attention | ⬜ phase 7 |
| User profile — the assistant accounts for your interests and style | ⬜ phase 7 |
| The assistant's "soul": character and values that never drift silently | ⬜ phase 7 |
| Calendar and reminders inside the chat | ⬜ phase 9 |
| Natural-language access to every command | ⬜ phase 20 |
| External CLI tools invoked from the chat (whitelisted, audited) | ⬜ phase 15 |
| Diagrams (PlantUML + ELK) and charts (JFreeChart) | ⬜ phases 16–17 |
| Voice input (Whisper) and speech output | ⬜ phase 18 |

---

## Quick start

**Requirements:** JDK 25 (OpenJDK is enough), [Ollama](https://ollama.com), ~16 GB RAM. A GPU is optional but makes models noticeably faster.

```bash
# 1. run the local model server
ollama serve

# 2. pull the models
ollama pull qwen2.5:14b        # chat
ollama pull qwen2.5:7b         # summarization and the LLM judge
ollama pull nomic-embed-text   # embeddings (768 dimensions)

# 3. run the app
./gradlew run
```

If your local model tags differ, override them by environment variable — no file edits needed:

```bash
export SPRING_AI_OLLAMA_CHAT_MODEL=qwen2.5:14b-ctx64k:latest
export REMEMBRANCER_JUDGE_MODEL=qwen2.5:7b-instruct-q5_k_m
```

> Note: the tags `qwen2.5:14b-instruct` / `qwen2.5:7b-instruct` **do not exist** in the Ollama library. The pre-flight check verifies the model is present and refuses to start with a clear diagnostic instead of failing later.

On first launch you get a splash screen with a resource check. If everything is ready, the main window opens; if not, a diagnostic screen tells you exactly what is missing.

**Slash commands** (the full table is in [docs/README.md](docs/README.md)):

```
/topic <name>     bind the chat to a topic      /search <query>   semantic search
/end              close the session now         /knowledge        knowledge index
/pending          deferred operations           /backup           snapshot the profile
/retry <id|all>   retry a deferred operation    /restore <file>   restore a profile
```

---

## Architecture in one screen

A **layered monolith** whose boundaries are enforced by a test, not by convention
(`ArchitectureTest.java`, ArchUnit):

```
ui        → {services, i18n, llm}      JavaFX, Markdown editor, status bar
core      → {services, llm}            orchestration, @Tool retrieval
services  → {storage, properties, llm} business logic, backup/restore, queue
llm       → {storage, properties}       ChatClient, advisors, judge
storage   → properties                 repositories, SQLite pools, Flyway
```

Design decisions that carry most of the weight:

- **Everything in SQLite.** Content and its embedding commit in one transaction; one schema (Flyway); no file migrations. Only archives, prompts, generated media and logs stay on disk.
- **Single writer.** All writes serialize through a writer pool of size 1 with `journal_mode=WAL`; reads use a pool of 4. The UI blocks only while an archive/summarize/persist operation is in flight.
- **Lazy retrieval.** Only light context enters the prompt (soul, compressed profile, summary titles, knowledge index). The LLM pulls entity content itself through `@Tool`.
- **Fail-fast.** Functional failures surface immediately in the UI; no hidden fallbacks. Warnings are reserved for resources (RAM, disk).
- **Portable profile.** The whole workspace is one unit of backup: `VACUUM INTO` under a write lock, a manifest with schema version and SHA-256 per component, and a two-phase restore that verifies before it touches anything.

Full detail: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/DATA_MODEL.md](docs/DATA_MODEL.md).

---

## Data and privacy

```
~/.remembrancer/
├── remembrancer.db     # SQLite: messages, summaries, topics, knowledge, artifacts, embeddings
├── archives/            # raw conversations (ZIP, cold backup)
├── prompts/             # task prompts, editable without a rebuild
├── generated/           # diagrams, charts, images
├── scratch/             # your zone — the app never writes here
└── logs/                # application and tool logs
```

The application makes **no outbound calls**. Models run locally, embeddings are always local, and there is no telemetry. `/backup` produces a verified snapshot; `/restore` verifies checksums and applies the profile in two phases.

---

## How this was built

This project was developed through an **agentic development loop** — the same idea as a Ralph loop:

- the roadmap lives in `phases/` as step specs, and `docs/INDEX.md` is the cross-phase table of all 113 steps (49 done so far — phases 0–6);
- `ralph/STATE.md` is the single source of truth for "where are we now", read at the start of every iteration;
- an AI agent implements one step at a time against the specs, and every deviation it takes has to be justified in `ralph/DECISIONS.md` — the journal of agent decisions that were not in the plan.

I own the roadmap, the architecture, the invariants and the review of every change. The specs, the architecture rules and the test suite are the contract; the agent is the implementer. Layer boundaries, concurrency rules and the "no silent drift" guarantees are enforced by tests (`ArchitectureTest`, `InvariantsTest`), not by good intentions.

---

## Documentation

| File | Contents |
|---|---|
| [docs/CONCEPT.md](docs/CONCEPT.md) | What it is and why |
| [docs/README.md](docs/README.md) | Full manual (RU): installation, all commands, configuration |
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | Functional and non-functional requirements, acceptance criteria |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Layers, tasks, models, decisions |
| [docs/ENGINEERING.md](docs/ENGINEERING.md) | Engineering standards: layers, Spring Boot idioms, Lombok, quality |
| [docs/DATA_MODEL.md](docs/DATA_MODEL.md) | SQLite schema, archive formats |
| [docs/WORKFLOWS.md](docs/WORKFLOWS.md) | Business processes (WF-\*) |
| [docs/ROADMAP.md](docs/ROADMAP.md) | Development order, phases 0–20 |
| [docs/INDEX.md](docs/INDEX.md) | Cross-phase table of all steps |
| [docs/GLOSSARY.md](docs/GLOSSARY.md) | Terms and conventions |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Decision registry (D-\*) |
| [docs/INVARIANTS.md](docs/INVARIANTS.md) | Invariants that must never break (I-\*) |

---

## Building and testing

```bash
./gradlew build   # compile + tests
./gradlew test    # 745 tests, 93 classes
./gradlew run     # run from sources
```

A native installer (`.dmg`, `.exe`, `.deb`) is planned for phase 13 via `jpackage`; until then, run from sources.

---

## License

[MIT](LICENSE) — see the `LICENSE` file in the repository root.
