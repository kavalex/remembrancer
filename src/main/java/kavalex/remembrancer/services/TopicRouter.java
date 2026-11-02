package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Роутер первого сообщения к теме (шаг 03-05, WF-6, FR-D-06, FR-G-02, FR-G-07).
 *
 * <p>Определяет, привязывать ли сессию к теме автоматически:
 * <ul>
 *   <li>у сессии уже есть тема → {@link TopicDecision.KeepExisting}, без вычислений;</li>
 *   <li>иначе → {@link TopicDecision.NeedsSelection} со списком активных тем; тему
 *       выбирает пользователь (кнопки, 03-07).</li>
 * </ul>
 *
 * <p><b>Почему авто-выбора нет.</b> Раньше тема угадывалась классификатором
 * GLiNER2.5-Decide, но цена (872 МБ модели, ~2.7 ГБ RSS, английская обучающая
 * выборка при русскоязычном продукте, лимит 512 токенов) не окупала единственную
 * полезную точку применения (D-GLINER-RETIRED). Автоопределение темы вернётся на
 * эмбеддингах в Phase 4 (`phase-04-embedding-router`), когда появится кэш
 * {@code topics.embedding}.
 *
 * <p><b>Сбой не блокирует диалог</b> (FR-G-07): роутер только читает активные темы;
 * сообщение уходит в LLM независимо от выбора (WF-6).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TopicRouter {

    private final TopicRepository topicRepository;

    /**
     * Определяет тему первого сообщения.
     *
     * @param currentTopicId текущая тема сессии; {@code null} — темы ещё нет
     * @return решение: сохранить существующую тему либо предложить выбор
     */
    public TopicDecision route(String currentTopicId) {
        if (currentTopicId != null && !currentTopicId.isBlank()) {
            return new TopicDecision.KeepExisting(currentTopicId);
        }

        List<TopicRow> rows = topicRepository.findActive();
        if (rows.isEmpty()) {
            log.warn("Нет активных тем — выбор темы недоступен");
        }
        List<TopicChoice> options = rows.stream()
                .map(row -> new TopicChoice(row.topicId(), row.displayName()))
                .toList();
        return new TopicDecision.NeedsSelection(options);
    }
}
