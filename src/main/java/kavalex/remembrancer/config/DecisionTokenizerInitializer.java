package kavalex.remembrancer.config;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.decision.DecisionTokenizer;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Инициализация DeBERTa-v3 токенизатора при старте (шаг 03-02, ENGINEERING §3.4).
 *
 * <p>Если {@code tokenizer.json} присутствует — запрашивает ленивый бин {@link DecisionTokenizer}
 * (загрузка и лог {@code tokenizer_load_ms}). Иначе — WARN и откладывает критичность на pre-flight
 * (Phase 6). Бин запрашивается через {@link ObjectProvider}, чтобы не форсировать его создание при
 * отсутствии файла.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DecisionTokenizerInitializer implements ApplicationRunner {

    private static final String README_PATH = "models/decision/README.md";

    private final WorkspaceInitializer workspaceInitializer;
    private final RemembrancerProperties properties;
    private final ObjectProvider<DecisionTokenizer> decisionTokenizerProvider;

    @Override
    public void run(ApplicationArguments args) {
        Path tokenizerPath = DecisionModel.resolve(workspaceInitializer.getWorkspaceRoot(),
                properties.getDecision().getTokenizerPath());
        if (!Files.isRegularFile(tokenizerPath)) {
            log.warn("Токенизатор DeBERTa-v3 не найден: {}. Загрузка отложена; "
                            + "критичность проверяется pre-flight (Phase 6). Инструкция: {}",
                    tokenizerPath, workspaceInitializer.getWorkspaceRoot().resolve(README_PATH));
            return;
        }

        DecisionTokenizer tokenizer = decisionTokenizerProvider.getIfAvailable();
        if (tokenizer == null) {
            log.warn("Бин DecisionTokenizer недоступен, загрузка токенизатора пропущена");
            return;
        }
        log.info("DeBERTa-v3 tokenizer готов: path={}", tokenizerPath);
    }
}
