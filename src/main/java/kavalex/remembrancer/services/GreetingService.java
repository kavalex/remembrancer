package kavalex.remembrancer.services;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Формирует приветствие после завершения сессии (шаг 02-04, WF-2 §4.2, шаг 14).
 *
 * <p>Не использует {@code I18n} — возвращает структуру {@link GreetingAfterSession};
 * выбор i18n-ключа — в {@code ChatController}.
 */
@Service
@Slf4j
public class GreetingService {

    /**
     * Создаёт приветствие на основе результата завершения сессии.
     *
     * <p>Если саммари отсутствует или его сниппет пуст — {@link GreetingAfterSession#withoutSummary()}.
     *
     * @param outcome результат завершения сессии (не {@code null})
     * @return приветствие (не {@code null})
     */
    public GreetingAfterSession greetingAfterSession(SessionEndOutcome outcome) {
        return outcome.summary()
                .map(SummaryContent::summary)
                .map(SummarySnippets::snippet)
                .filter(s -> !s.isEmpty())
                .map(GreetingAfterSession::withSummary)
                .orElseGet(GreetingAfterSession::withoutSummary);
    }
}
