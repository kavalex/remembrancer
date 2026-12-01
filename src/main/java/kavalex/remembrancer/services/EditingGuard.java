package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ProcessingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Проверка «можно ли сейчас править данные» (шаг 05-09, I-23).
 *
 * <p>Вынесена из {@link EditService}, чтобы сам редакторный сервис оставался чистым
 * маршрутизатором без обращений к {@code storage}: он зависит только от сервисов,
 * а знание о таблице {@code processing} живёт в одном маленьком компоненте.
 *
 * <p>Блокируют правку три шага завершения сессии — {@code archive}, {@code summarize},
 * {@code persist}: они держат writer-lock и меняют те же таблицы, что и редактор.
 * Рефлексия ({@code reflect-*}) не блокирует — она не удерживает лок на всё время
 * работы (D-REFLECTION-NON-BLOCKING-UI).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EditingGuard {

    private final ProcessingRepository processingRepository;

    /**
     * {@code true}, если идёт завершение сессии и правка запрещена.
     *
     * <p>Проверяется <b>активный</b> шаг ({@code active = 1}), а не последний
     * записанный: {@code clear()} снимает признак активности, и раньше правка
     * оставалась заблокированной навсегда — до следующего завершения сессии,
     * а после перезапуска приложения — уже навсегда (I-23: блокировка только
     * <em>во время</em> шага).
     */
    public boolean isBlocked() {
        String step = processingRepository.getActiveStep();
        boolean blocked = SessionEndService.STEP_ARCHIVE.equals(step)
                || SessionEndService.STEP_SUMMARIZE.equals(step)
                || SessionEndService.STEP_PERSIST.equals(step);
        if (blocked) {
            log.debug("Правка заблокирована: шаг завершения сессии {}", step);
        }
        return blocked;
    }
}
