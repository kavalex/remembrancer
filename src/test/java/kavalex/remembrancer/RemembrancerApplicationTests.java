package kavalex.remembrancer;

import kavalex.remembrancer.core.RetrievalService;
import kavalex.remembrancer.llm.DialogToolProvider;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/test-workspace")
class RemembrancerApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoadsWithCoreBeans() {
        assertThat(context.getBean(WorkspaceInitializer.class)).isNotNull();
        assertThat(context.getBean("dialogChatClient", ChatClient.class)).isNotNull();
        assertThat(context.getBean("summarizeChatClient", ChatClient.class)).isNotNull();
    }

    /**
     * Шаг 02-06: контекст поднимается без {@code NoUniqueBeanDefinitionException};
     * {@link RetrievalService} зарегистрирован как {@link DialogToolProvider};
     * {@code summarizeChatClient} создан без {@code List<DialogToolProvider>}
     * (получает свою сигнатуру).
     */
    @Test
    void dialogChatClientHasExactlyOneToolProviderAndItIsRetrievalService() {
        Map<String, DialogToolProvider> providers = context.getBeansOfType(DialogToolProvider.class);
        assertThat(providers).hasSize(1);
        assertThat(providers.values().iterator().next()).isInstanceOf(RetrievalService.class);

        // dialogChatClient создаётся (не падает на инъекции List<DialogToolProvider>).
        assertThat(context.getBean("dialogChatClient", ChatClient.class)).isNotNull();
        // summarizeChatClient использует свою, отдельную, фабрику — без List<DialogToolProvider>.
        assertThat(context.getBean("summarizeChatClient", ChatClient.class)).isNotNull();
    }
}
