# Шаг 05-03: Локализация валидации и javadoc каталога

## Мета

| | |
|---|---|
| **Шаг** | 05-03 (audit-fixup) |
| **Фаза** | Phase 5 — Audit Fixup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | 05-02 (audit-fixup) |
| **Разблокирует** | 05-04 (audit-fixup) |

## Цель

Убрать из сервисного слоя русские литералы и вернуть локализацию туда, где живёт `I18n` (UI),
а также привести javadoc `KnowledgeService.catalog` в соответствие с SQL-порядком.

## Что уже есть

- `services/EditorValidator` — `@Component`, статeless; `SOUL_SECTIONS = List.of("## Характер","## Ценности","## Стиль")`,
  `PROFILE_SECTION = "## Интересы"`; бросает `IllegalArgumentException` с русскими литералами.
- Ключи `edit.validation.soul`, `edit.validation.profile` есть в трёх бандлах (`messages*.properties`,
  156 строк каждый), но `grep -rn "edit.validation" src/main/java` даёт 0 совпадений.
- Путь до UI: `ui/EditCoordinator` → `chatView.showError(i18n.get("edit.error", String.valueOf(e.getMessage())))`;
  `edit.error` = «Не удалось сохранить: {0}» / «Failed to save: {0}».
- Принцип проекта: сервисы не возвращают локализованные строки (javadoc `GreetingService`,
  `docs/ENGINEERING.md` §8).
- `KnowledgeService.catalog(int)` javadoc обещает «последние `limit` знаний»; на деле
  `JdbcKnowledgeRepository.findAll/findByCategory/findBySource/findByScope` сортируют
  `ORDER BY display_name, knowledge_id`, а `toRefs(rows, limit)` просто берёт `subList(0, limit)`.
- Единственное кастомное исключение в проекте — `llm/GuardrailDeniedException`; в `services/` своих
  исключений пока нет.

## Задачи

1. **`services/ValidationException`** — новый класс `public class ValidationException extends IllegalArgumentException`
   с полем `private final String messageKey` и аксессором `messageKey()`:
   - `public ValidationException(String messageKey)` — `super(messageKey)`;
   - `public ValidationException(String messageKey, Object... args)` — если нужен `MessageFormat` с
     аргументами, хранить и их (`Object[] args()`); базовый вариант — без аргументов.
   Javadoc: исключение несёт **ключ** ресурса, а не текст; рендеринг — обязанность `ui`.
2. **`services/EditorValidator`** — вместо литералов бросать `ValidationException` с ключами:
   `edit.validation.soul`, `edit.validation.profile`, `edit.validation.knowledge`,
   `edit.validation.artifact`. Для «отсутствует раздел X» использовать один ключ с аргументом
   (`edit.validation.soul.missing={0}`), чтобы сообщение оставалось конкретным.
3. **`ui/EditCoordinator`** — при `ValidationException` рендерить
   `i18n.get(e.messageKey(), e.args())`; при прочих `RuntimeException` — прежнее поведение
   (`edit.error`). Разделять ветки `catch`.
4. **i18n** — добавить в все три бандла: `edit.validation.knowledge`, `edit.validation.artifact`,
   `edit.validation.soul.missing={0}`, `edit.validation.profile.missing={0}`; существующие
   `edit.validation.soul`/`edit.validation.profile` использовать как «общий» текст. Паритет ключей
   обязателен (`I18nBundleParityTest`).
5. **`KnowledgeService`** — исправить javadoc `catalog(int)` и `catalog(KnowledgeCategory, int)`:
   «Оглавление знаний в алфавитном порядке `display_name` (не «последние»)».

## Ссылки

`docs/ENGINEERING.md` §8 (сервисы не локализуют), §3.5; `docs/REQUIREMENTS.md` FR-EDIT-01;
`docs/INTERNATIONALIZATION.md` (бандлы, паритет ключей); `ralph/DECISIONS.md` D-FAIL-FAST.

## Критерий завершения

```bash
./gradlew build   # SUCCESS
```

```bash
grep -rn "edit.validation" src/main/java/kavalex/remembrancer/   # только services/EditorValidator и ui/EditCoordinator
grep -rn "[А-Яа-я]" src/main/java/kavalex/remembrancer/services/EditorValidator.java   # пусто (кроме javadoc-комментариев, если есть)
```

Тесты:
- `EditorValidatorTest` — проверять `ValidationException` и `messageKey()`, а не текст.
- `EditCoordinatorTest` — `ValidationException` → `chatView.showError(i18n.get(key, args))`;
  обычный `RuntimeException` → `edit.error`.
- `I18nBundleParityTest` — зелёный (новые ключи во всех трёх бандлах).

## Что НЕ делается

- Локализация сообщений `IllegalArgumentException` в `KnowledgeService`/`ArtifactService` (они про
  программные ошибки, а не про пользовательский ввод) — вне рамок аудита.
- Переход на `MessageSource` Spring — проект использует `ResourceBundle` через `I18n`.
