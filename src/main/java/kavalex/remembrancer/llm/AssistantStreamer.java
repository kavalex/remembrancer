package kavalex.remembrancer.llm;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

/**
 * Запуск потокового ответа ассистента — единственное место, где {@code ui} получает
 * стрим LLM (05-audit-52).
 *
 * <p><b>Зачем отдельный бин.</b> Раньше {@code ChatStreamCoordinator} (слой {@code ui})
 * напрямую держал {@code ChatClient} и работал с {@code Flux}/{@code Disposable}. Порт
 * {@code DialogStreamControl} покрывал только отмену, поэтому декларируемая граница
 * «вендорные типы не выходят за пределы {@code llm}» держалась на честном слове.
 * Теперь вызывающий слой видит {@link AssistantStream} и
 * {@link AssistantStreamListener} — обычные интерфейсы без Spring AI и Reactor.
 *
 * <p><b>Накопление текста.</b> Ответ собирается здесь, а не в UI: вызывающему нужен
 * полный текст для записи реплики и частичный — при отмене (FR-RP-03). Раньше для этого
 * в сигнатуру {@code startStream} передавался {@code StringBuffer} из UI, то есть
 * вызывающий слой владел состоянием чужого стрима.
 *
 * <p>{@link StringBuffer} (а не {@code StringBuilder}): дописывает реактивный поток,
 * читает вызывающий при отмене с другого потока.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantStreamer {

    @Qualifier("dialogChatClient")
    private final ChatClient dialogChatClient;

    /**
     * Запускает генерацию ответа и возвращает управление сразу — не дожидаясь ни первого
     * токена, ни завершения.
     *
     * <p>Подписка создаётся <b>до</b> возврата, поэтому синхронно завершившийся поток
     * (отказ guardrail'а, пустой ответ) уже доставил терминальное событие слушателю.
     * Это ожидаемо: слушатель должен быть готов к вызову из метода {@code start}.
     *
     * @param conversationId идентификатор диалога для памяти (в Spring AI 2.x обязателен)
     * @param userText       реплика пользователя
     * @param listener       получатель событий
     * @return управление потоком: накопленный текст и отмена
     */
    public AssistantStream start(String conversationId, String userText,
                                 AssistantStreamListener listener) {
        StringBuffer accumulated = new StringBuffer();
        Flux<String> content = dialogChatClient.prompt()
                .user(userText)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .stream()
                .content();

        Disposable subscription = content.subscribe(
                chunk -> {
                    accumulated.append(chunk);
                    listener.onChunk(chunk);
                },
                error -> listener.onError(error, accumulated.toString()),
                () -> listener.onComplete(accumulated.toString()));

        log.debug("Поток ответа запущен (conversationId={})", conversationId);
        return new ActiveStream(subscription, accumulated);
    }

    /** Поток, живущий ровно столько, сколько подписка Reactor. */
    private record ActiveStream(Disposable subscription, StringBuffer buffer)
            implements AssistantStream {

        @Override
        public String accumulated() {
            return buffer.toString();
        }

        @Override
        public void cancel() {
            // dispose() идемпотентен; после завершения потока — no-op.
            subscription.dispose();
        }
    }
}
