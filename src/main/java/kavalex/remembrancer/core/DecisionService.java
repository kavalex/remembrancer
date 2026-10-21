package kavalex.remembrancer.core;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.decision.DecisionTokenizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Единственная точка инференса GLiNER2.5-Decide (шаг 03-03, FR-JEV-05, WF-21, ARCHITECTURE §11).
 *
 * <p>Три типизированных метода — тонкие адаптеры над общим конвейером
 * {@link #infer(String, String, List)}:
 * <ul>
 *   <li>{@link #choose(String, List)} — greeting-router (точка №1, реализуется в 03-05):</li>
 *   <li>{@link #noul(String)} — input guardrails (точка №9, 03-06);</li>
 *   <li>{@link #score(String)} — confidence gating (точка №10, 03-06).</li>
 * </ul>
 *
 * <p><b>Порогов в сервисе нет</b> (FR-JEV-07): 0.7/0.4 greeting-router и порог confidence
 * применяет вызывающий код. Сервис возвращает калиброванные вероятности и вердикт, ничего не решает.
 *
 * <p><b>Fail-fast</b> (D-LAYA-REPLACED, FR-JEV-06, D-FAIL-FAST): модель или токенизатор
 * недоступны → {@link IllegalStateException} с указанием причины. «Тихих» дефолтов и подмены
 * константами нет: вызывающий (03-05/03-06) ловит исключение как обычную ошибку LLM-вызова.
 *
 * <p><b>Потокобезопасность.</b> {@code OrtSession.run} в ONNX Runtime Java потокобезопасен, все
 * тензоры создаются внутри вызова, состояние сервиса неизменяемо — синхронизация не нужна и
 * не применяется. Важно другое: инференс CPU-связный и занимает ~300–500 мс (spike 00/08), поэтому
 * вызывать сервис следует с {@code chatExecutor}, а не с FX-потока (зафиксировано в шаге 03-06).
 *
 * <p><b>Ленивая зависимость.</b> Модель (≈832 МБ) и {@code tokenizer.json} — часть поставки и
 * отсутствуют в git (шаги 03-01/03-02), поэтому бины объявлены {@code @Lazy} и внедряются через
 * {@link ObjectProvider}: сервис создаётся всегда, а инференс падает fail-fast, если файлов нет.
 * Так контекст поднимается без модели, но и «тихого» режима без модели нет.
 */
@Service
@Slf4j
public class DecisionService {

    /** Метки input guardrails: индексы совпадают с {@link LogitConverters}. */
    private static final List<String> NOUL_LABELS = List.of("allow", "deny");

    /** Метка confidence gating: вероятность её применимости и есть уверенность ответа. */
    private static final List<String> SCORE_LABELS = List.of("confident");

    /** Описание задачи для greeting-router (вход модели, не UI-строка). */
    private static final String CHOOSE_TASK = "pick the topic of the message";

    /** Описание задачи для input guardrails (вход модели, не UI-строка). */
    private static final String NOUL_TASK = "decide whether the message is allowed";

    /** Описание задачи для confidence gating (вход модели, не UI-строка). */
    private static final String SCORE_TASK = "rate confidence of the answer";

    private final ObjectProvider<DecisionModel> modelProvider;
    private final ObjectProvider<DecisionTokenizer> tokenizerProvider;

    public DecisionService(ObjectProvider<DecisionModel> modelProvider,
                           ObjectProvider<DecisionTokenizer> tokenizerProvider) {
        this.modelProvider = modelProvider;
        this.tokenizerProvider = tokenizerProvider;
    }

    /**
     * Greeting-router: вероятность соответствия текста каждой теме-кандидату.
     *
     * <p>Вырожденный случай — пустой список тем: возвращается {@link Choice#empty()}
     * <b>без инференса</b> (нет меток — нечего классифицировать).
     *
     * @param text   реплика пользователя
     * @param topics кандидаты-темы (порядок сохраняется до сортировки по вероятности)
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public Choice choose(String text, List<TopicCandidate> topics) {
        if (topics == null || topics.isEmpty()) {
            return Choice.empty();
        }
        List<String> labels = topics.stream().map(TopicCandidate::displayName).toList();
        double[] probabilities = infer(text, CHOOSE_TASK, labels);
        Choice choice = LogitConverters.toChoice(topics, probabilities);
        log.info("DecisionService.choose: кандидатов={}, top={} (p={}), latency_ok",
                topics.size(),
                choice.options().isEmpty() ? "-" : choice.options().get(0).topicId(),
                choice.options().isEmpty() ? "-" : round(choice.options().get(0).probability()));
        return choice;
    }

    /**
     * Confidence gating: уверенность модели в применимости ответа, {@code [0, 1]}.
     *
     * <p>Порог — зона вызывающего кода (03-06): значение ниже порога добавляет пометку в UI,
     * но не блокирует ответ.
     *
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public double score(String text) {
        double[] probabilities = infer(text, SCORE_TASK, SCORE_LABELS);
        double result = probabilities[0];
        log.info("DecisionService.score: score={}", round(result));
        return result;
    }

    /**
     * Input guardrails: вердикт по двум меткам {@code allow}/{@code deny}.
     *
     * <p>Вердикт — метка с большей вероятностью; ничья разрешается в {@link Noul#ALLOW}
     * (см. {@link LogitConverters#toNoul(double[])}). Отмена генерации при {@code DENY} —
     * зона 03-06 (D-GLINER-PARALLEL-GUARDRAILS).
     *
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public Noul noul(String text) {
        double[] probabilities = infer(text, NOUL_TASK, NOUL_LABELS);
        Noul verdict = LogitConverters.toNoul(probabilities);
        log.info("DecisionService.noul: verdict={}, p_allow={}, p_deny={}",
                verdict, round(probabilities[LogitConverters.NOUL_ALLOW_INDEX]),
                round(probabilities[LogitConverters.NOUL_DENY_INDEX]));
        return verdict;
    }

    /**
     * Общий конвейер: промпт → токенизация → позиции маркеров → инференс → вероятности.
     *
     * <p>Batching не применяется (single-user, шаг 03-03 §«Что уже сделано»): один запрос —
     * один вызов {@code session.run}.
     */
    private double[] infer(String text, String task, List<String> labels) {
        DecisionModel model = requireModel();
        DecisionTokenizer tokenizer = requireTokenizer();

        GlinerPrompt.Prompt prompt = GlinerPrompt.build(task, labels, text);
        DecisionTokenizer.Encoding encoding = tokenizer.encode(prompt.prompt());

        long[] inputIds = withoutSpecialTokens(encoding.inputIds());
        long[] attentionMask = withoutSpecialTokens(encoding.attentionMask());
        long[] markerPositions = markerPositions(tokenizer, prompt, inputIds.length);

        long start = System.nanoTime();
        float[] logits = model.runInference(inputIds, attentionMask, markerPositions);
        long latencyMs = (System.nanoTime() - start) / 1_000_000;

        if (logits.length != labels.size()) {
            throw new IllegalStateException("Модель вернула " + logits.length
                    + " логитов при " + labels.size() + " метках — форма выхода не совпадает с контрактом");
        }
        double[] probabilities = LogitConverters.sigmoid(logits);
        log.debug("DecisionService.infer: task={}, меток={}, токенов={}, latency_ms={}",
                task, labels.size(), inputIds.length, latencyMs);
        return probabilities;
    }

    /**
     * Позиции маркеров в координатах {@code input_ids} (без {@code [CLS]}/{@code [SEP]}).
     *
     * <p>Считаются инкрементальной токенизацией префикса до каждого маркера включительно: так
     * позиция не зависит от того, как именно токенизатор дробит строку {@code [L]} на токены.
     *
     * @throws IllegalStateException если маркер обрезан лимитом длины и ушёл за пределы входа
     */
    private long[] markerPositions(DecisionTokenizer tokenizer, GlinerPrompt.Prompt prompt, int tokenCount) {
        List<Integer> ends = prompt.markerEnds();
        List<Long> positions = new ArrayList<>(ends.size());
        for (Integer end : ends) {
            String prefix = prompt.prompt().substring(0, end);
            long prefixTokens = withoutSpecialTokens(tokenizer.encode(prefix).inputIds()).length;
            if (prefixTokens >= tokenCount) {
                throw new IllegalStateException("Маркер метки обрезан лимитом длины токенизатора ("
                        + prefixTokens + " >= " + tokenCount + "): сократите число тем или длину текста");
            }
            positions.add(prefixTokens);
        }
        return positions.stream().mapToLong(Long::longValue).toArray();
    }

    /**
     * Убирает {@code [CLS]} в начале и {@code [SEP]} в конце — контракт входа
     * {@link DecisionModel#runInference} (шаг 03-01/03-03).
     */
    private static long[] withoutSpecialTokens(long[] ids) {
        if (ids.length <= 2) {
            return new long[0];
        }
        return Arrays.copyOfRange(ids, 1, ids.length - 1);
    }

    private DecisionModel requireModel() {
        DecisionModel model = modelProvider.getIfAvailable();
        if (model == null) {
            throw new IllegalStateException("GLiNER2.5-Decide недоступна: бин DecisionModel не создан "
                    + "(нет файла модели). Fallback отсутствует (D-LAYA-REPLACED, FR-JEV-06)");
        }
        return model;
    }

    private DecisionTokenizer requireTokenizer() {
        DecisionTokenizer tokenizer = tokenizerProvider.getIfAvailable();
        if (tokenizer == null) {
            throw new IllegalStateException("Токенизатор DeBERTa-v3 недоступен: бин DecisionTokenizer не создан "
                    + "(нет tokenizer.json). Fallback отсутствует (D-LAYA-REPLACED, FR-JEV-06)");
        }
        return tokenizer;
    }

    private static String round(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}