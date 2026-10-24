package kavalex.remembrancer.ui;

import java.util.List;

public record TopicOption(String topicId, String displayName) {
    public static List<TopicOption> fromChoice(List<kavalex.remembrancer.core.ChoiceOption> options) {
        if (options == null) {
            return List.of();
        }
        return options.stream()
                .map(o -> new TopicOption(o.topicId(), null))
                .toList();
    }
}
