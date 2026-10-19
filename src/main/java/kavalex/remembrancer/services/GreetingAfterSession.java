package kavalex.remembrancer.services;

/**
 * Приветствие после завершения сессии (шаг 02-04, WF-2 §4.2, шаг 14).
 *
 * <p>Инвариант: {@code withSummary=true} подразумевает непустой {@code summarySnippet}
 * (формально невыразимо обратное).
 *
 * @param withSummary    показывать ли фрагмент саммари
 * @param summarySnippet сниппета саммари (не пуст при {@code withSummary=true})
 */
public record GreetingAfterSession(boolean withSummary, String summarySnippet) {

    /**
     * Приветствие без саммари (пустая сессия).
     */
    public static GreetingAfterSession withoutSummary() {
        return new GreetingAfterSession(false, "");
    }

    /**
     * Приветствие с фрагментом саммари.
     *
     * @param snippet сниппета саммари (не пуст)
     * @throws IllegalArgumentException если {@code snippet} пуст или {@code null}
     */
    public static GreetingAfterSession withSummary(String snippet) {
        if (snippet == null || snippet.isEmpty()) {
            throw new IllegalArgumentException("summary snippet must not be empty; use withoutSummary()");
        }
        return new GreetingAfterSession(true, snippet);
    }
}
