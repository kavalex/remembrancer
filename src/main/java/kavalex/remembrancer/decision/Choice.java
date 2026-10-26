package kavalex.remembrancer.decision;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Типизированный ответ «выбор из списка» для greeting-router (шаг 03-03, FR-JEV-05, GLOSSARY «Choice»).
 *
 * <p>{@link DecisionService#choose(String, List)} возвращает распределение вероятностей по всем
 * кандидатам, отсортированное по убыванию. Вырожденный случай (пустой список тем) —
 * {@link #empty()} без инференса.
 *
 * <p>Пороги 0.7/0.4 (WF-6: авто-выбор / показ списка) применяет вызывающий код (03-05), а не этот
 * тип и не сервис.
 *
 * @param options опции, отсортированные по убыванию вероятности
 */
public record Choice(List<ChoiceOption> options) {

    /**
     * Защита от мутаций: список копируется в неизменяемый.
     */
    public Choice {
        options = List.copyOf(options);
    }

    /**
     * Пустой результат без инференса (пустой список тем).
     */
    public static Choice empty() {
        return new Choice(List.of());
    }

    /**
     * Сортирует опции по убыванию вероятности.
     */
    public static Choice sorted(List<ChoiceOption> options) {
        List<ChoiceOption> copy = new ArrayList<>(options);
        copy.sort(Comparator.comparingDouble(ChoiceOption::probability).reversed());
        return new Choice(copy);
    }
}
