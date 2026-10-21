package kavalex.remembrancer.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Преобразование логитов GLiNER2.5-Decide в типизированные ответы (шаг 03-03, FR-JEV-05, WF-21).
 *
 * <p><b>Почему sigmoid, а не softmax.</b> GLiNER — marker-based модель: выход содержит по одному
 * логиту на каждый маркер метки, и каждая метка оценивается <b>независимо</b> — вопрос «подходит
 * ли текст под метку», а не «какая из меток побеждает в состязании». Softmax нормировал бы метки
 * к сумме 1 и сломал бы шкалу порогов WF-6: пороги {@code 0.7} (авто-выбор темы) и {@code 0.4}
 * (показать список) применяются к <b>одной и той же</b> вероятности и осмыслены только для
 * независимых sigmoid-оценок. Сумма вероятностей тем не равна 1 — это нормально и по контракту
 * шага: «распределение вероятностей по кандидатам» = отсортированный набор независимых оценок.
 *
 * <p>Класс содержит только статические чистые функции: тестируется без ORT-сессии и без модели
 * (критерий завершения шага 03-03 №2).
 */
public final class LogitConverters {

    /** Индекс метки {@code allow} в двухметочном наборе {@link DecisionService#noul(String)}. */
    public static final int NOUL_ALLOW_INDEX = 0;

    /** Индекс метки {@code deny} в двухметочном наборе {@link DecisionService#noul(String)}. */
    public static final int NOUL_DENY_INDEX = 1;

    private LogitConverters() {
    }

    /**
     * Sigmoid по элементам: {@code 1 / (1 + e^(-x))}.
     *
     * <p>Реализовано устойчиво: до {@code -100} и после {@code +100} возвращаются насыщенные
     * значения {@code 0.0}/{@code 1.0}, без переполнения {@code Math.exp}.
     *
     * @param logits логиты модели, по одному на метку
     * @return вероятности {@code [0, 1]} в том же порядке
     */
    public static double[] sigmoid(float[] logits) {
        double[] probabilities = new double[logits.length];
        for (int i = 0; i < logits.length; i++) {
            probabilities[i] = sigmoid(logits[i]);
        }
        return probabilities;
    }

    /**
     * Sigmoid одного логита (устойчивый к переполнению).
     */
    public static double sigmoid(double logit) {
        if (logit >= 0) {
            return 1.0 / (1.0 + Math.exp(-logit));
        }
        double e = Math.exp(logit);
        return e / (1.0 + e);
    }

    /**
     * Строит {@link Choice}: {@code ChoiceOption(topicId, probability)} для каждого кандидата,
     * отсортированный по убыванию вероятности (топ-1 первым).
     *
     * <p>Порядок меток и кандидатов должен совпадать — сервис передаёт оценки в порядке
     * {@code topics}.
     *
     * @param topics       кандидаты-темы
     * @param probabilities вероятности из {@link #sigmoid(float[])}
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
     * <p>Вердикт — метка с большей вероятностью; ничья (равные вероятности) разрешается в
     * {@code ALLOW}: запрет требует уверенного отказа, а не неопределённости (deny-as-более-строгий
     * вариант ложно блокировал бы обычные реплики).
     *
     * @param probabilities вероятности из {@link #sigmoid(float[])}; 0 — allow, 1 — deny
     */
    public static Noul toNoul(double[] probabilities) {
        if (probabilities.length < 2) {
            throw new IllegalArgumentException("Нужны вероятности allow и deny, получено: " + probabilities.length);
        }
        return probabilities[NOUL_ALLOW_INDEX] >= probabilities[NOUL_DENY_INDEX] ? Noul.ALLOW : Noul.DENY;
    }
}