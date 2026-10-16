package kavalex.remembrancer;

import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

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
}
