package kavalex.remembrancer.decision;

import java.util.ArrayList;
import java.util.List;

/**
 * Преобразование логитов GLiNER2.5-Decide в типизированные ответы (шаг 03-03, FR-JEV-05, WF-21).
 *
 * <p><b>Softmax внутри одного вопроса.</b> Эталонная реализация применяет к логитам меток одного
 * вопроса устойчивый softmax ({@code exp(z - max) / Σ exp(z - max)}); вероятности меток вопроса
 * в сумме дают 1. Каждый вызов {@link DecisionService} передаёт метки одного вопроса, поэтому
 * {@link #softmax(float[])} нормирует весь полученный массив. Пороги {@code 0.7}/{@code 0.4}
 * применяются к уже нормированной вероятности.
 *
 * <p>Класс содержит только статические чистые функции: тестируется без ORT-сессии и без модели.
 */
public final class LogitConverters {

    /** Индекс метки {@code allow} в двухметочном наборе {@link DecisionService#noul(String)}. */
    public static final int NOUL_ALLOW_INDEX = 0;

    /** Индекс метки {@code deny} в двухметочном наборе {@link DecisionService#noul(String)}. */
    public static final int NOUL_DENY_INDEX = 1;

    private LogitConverters() {
    }

    /**
     * Устойчивый softmax: {@code exp(z_i - max) / Σ exp(z_j - max)}.
     *
     * <p>Вычитание максимума предотвращает переполнение {@code Math.exp} при больших логитах.
     * Сумма результата всегда равна 1 (для непустого массива).
     *
     * @param logits логиты модели, по одному на метку одного вопроса
     * @return вероятности в том же порядке, сумма = 1
     */
    public static double[] softmax(float[] logits) {
        if (logits.length == 0) {
            return new double[0];
        }
        float max = logits[0];
        for (float logit : logits) {
            if (logit > max) {
                max = logit;
            }
        }
        double[] probabilities = new double[logits.length];
        double sum = 0;
        for (int i = 0; i < logits.length; i++) {
            double value = Math.exp((double) logits[i] - max);
            probabilities[i] = value;
            sum += value;
        }
        for (int i = 0; i < probabilities.length; i++) {
            probabilities[i] /= sum;
        }
        return probabilities;
    }

    /**
     * Строит {@link Choice}: {@code ChoiceOption(topicId, probability)} для каждого кандидата,
     * отсортированный по убыванию вероятности (топ-1 первым).
     *
     * <p>Порядок меток и кандидатов должен совпадать — сервис передаёт оценки в порядке
     * {@code topics}.
     *
     * @param topics       кандидаты-темы
     * @param probabilities вероятности из {@link #softmax(float[])}
     * @return отсортированный выбор
     * @throws IllegalArgumentException если длины не совпадают
     */
    public static Choice toChoice(List<TopicCandidate> topics, double[] probabilities) {
        if (topics.size() != probabilities.length) {
            throw new IllegalArgumentException("Число тем (" + topics.size()
                    + ") не совпадает с числом вероятностей (" + probabilities.length + ")");
        }
        List<ChoiceOption> options = new ArrayList<>(topics.size());
        for (int i = 0; i < topics.size(); i++) {
            options.add(new ChoiceOption(topics.get(i).topicId(), probabilities[i]));
        }
        return Choice.sorted(options);
    }

    /**
     * Строит {@link Noul} по вероятностям меток {@code allow}/{@code deny}.
     *
     * <p>Вердикт — метка с большей вероятностью; ничья разрешается в {@code ALLOW}: запрет
     * требует уверенного отказа, а неопределённость не должна блокировать обычные реплики.
     *
     * @param probabilities вероятности из {@link #softmax(float[])}; 0 — allow, 1 — deny
     */
    public static Noul toNoul(double[] probabilities) {
        if (probabilities.length < 2) {
            throw new IllegalArgumentException("Нужны вероятности allow и deny, получено: " + probabilities.length);
        }
        return probabilities[NOUL_ALLOW_INDEX] >= probabilities[NOUL_DENY_INDEX] ? Noul.ALLOW : Noul.DENY;
    }
}
