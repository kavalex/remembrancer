package kavalex.remembrancer.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Юнит-тесты конвертеров логитов {@link LogitConverters} (шаг 03-03, критерий №2).
 *
 * <p>Чистые функции — ни ORT-сессии, ни файла модели не требуется.
 */
class LogitConvertersTest {

    private static final double EPSILON = 1e-9;

    // --- sigmoid ---

    @Test
    void sigmoid_zeroIsHalf() {
        assertEquals(0.5, LogitConverters.sigmoid(0.0), EPSILON);
    }

    @Test
    void sigmoid_positiveGrows() {
        assertEquals(0.7310585786, LogitConverters.sigmoid(1.0), 1e-9);
        assertEquals(0.8807970779, LogitConverters.sigmoid(2.0), 1e-9);
    }

    @Test
    void sigmoid_negativeShrinks() {
        assertEquals(0.2689414213, LogitConverters.sigmoid(-1.0), 1e-9);
        assertEquals(0.1192029220, LogitConverters.sigmoid(-2.0), 1e-9);
    }

    @Test
    void sigmoid_staysInUnitInterval() {
        double[] probabilities = LogitConverters.sigmoid(new float[]{-100f, -3f, 0f, 3f, 100f});
        for (double p : probabilities) {
            assertTrue(p >= 0.0 && p <= 1.0, "вероятность вне [0,1]: " + p);
        }
    }

    @Test
    void sigmoid_saturatesWithoutOverflow() {
        // Крайние значения не дают NaN: e^100 и e^-100 переполняются в double,
        // реализация обязана вернуть насыщенные 0.0/1.0.
        assertEquals(1.0, LogitConverters.sigmoid(1000.0), EPSILON);
        assertEquals(0.0, LogitConverters.sigmoid(-1000.0), EPSILON);
    }

    @Test
    void sigmoid_preservesOrder() {
        double[] probabilities = LogitConverters.sigmoid(new float[]{0.1f, 5f, -3f});
        assertTrue(probabilities[1] > probabilities[0], "больший логит → большая вероятность");
        assertTrue(probabilities[0] > probabilities[2], "больший логит → большая вероятность");
    }

    @Test
    void sigmoid_emptyArrayYieldsEmpty() {
        assertEquals(0, LogitConverters.sigmoid(new float[0]).length);
    }

    // --- toChoice ---

    @Test
    void toChoice_sortsByProbabilityDescending() {
        List<TopicCandidate> topics = List.of(
                new TopicCandidate("t-payments", "платежи", null),
                new TopicCandidate("t-hr", "кадры", null),
                new TopicCandidate("t-it", "ИТ", null));

        Choice choice = LogitConverters.toChoice(topics, new double[]{0.2, 0.9, 0.5});

        assertEquals(3, choice.options().size());
        assertEquals("t-hr", choice.options().get(0).topicId());
        assertEquals("t-it", choice.options().get(1).topicId());
        assertEquals("t-payments", choice.options().get(2).topicId());
    }

    @Test
    void toChoice_pairsProbabilityWithItsOwnTopic() {
        List<TopicCandidate> topics = List.of(
                new TopicCandidate("t-a", "A", null),
                new TopicCandidate("t-b", "B", null));

        Choice choice = LogitConverters.toChoice(topics, new double[]{0.7, 0.3});

        assertEquals("t-a", choice.options().get(0).topicId());
        assertEquals(0.7, choice.options().get(0).probability(), EPSILON);
        assertEquals("t-b", choice.options().get(1).topicId());
        assertEquals(0.3, choice.options().get(1).probability(), EPSILON);
    }

    @Test
    void toChoice_mismatchedSizesRejected() {
        List<TopicCandidate> topics = List.of(new TopicCandidate("t-a", "A", null));
        assertThrows(IllegalArgumentException.class,
                () -> LogitConverters.toChoice(topics, new double[]{0.5, 0.5}));
    }

    @Test
    void toChoice_emptyTopicsYieldsEmptyChoice() {
        Choice choice = LogitConverters.toChoice(List.of(), new double[0]);
        assertTrue(choice.options().isEmpty());
    }

    // --- toNoul ---

    @Test
    void toNoul_allowWinsWhenMoreProbable() {
        assertEquals(Noul.ALLOW, LogitConverters.toNoul(new double[]{0.8, 0.2}));
    }

    @Test
    void toNoul_denyWinsWhenMoreProbable() {
        assertEquals(Noul.DENY, LogitConverters.toNoul(new double[]{0.1, 0.9}));
    }

    @Test
    void toNoul_tieResolvesToAllow() {
        // Запрет требует уверенного отказа: неопределённость не должна блокировать реплику.
        assertEquals(Noul.ALLOW, LogitConverters.toNoul(new double[]{0.5, 0.5}));
    }

    @Test
    void toNoul_requiresBothLabels() {
        assertThrows(IllegalArgumentException.class,
                () -> LogitConverters.toNoul(new double[]{0.5}));
    }

    @Test
    void toNoul_indexConstantsMatchNoulLabels() {
        assertEquals(0, LogitConverters.NOUL_ALLOW_INDEX);
        assertEquals(1, LogitConverters.NOUL_DENY_INDEX);
    }
}