package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RecommendationAiConfigTest {

    private final ApplicationContextRunner context =
            new ApplicationContextRunner().withUserConfiguration(RecommendationAiConfig.class);

    @Test
    void refusesToStartWithoutTheAiServerAddress() {
        context.run(started -> assertThat(started)
                .getFailure()
                .hasStackTraceContaining("recommendation.ai.base-url"));
    }

    @Test
    void buildsTheAiClientFromItsOwnSettingsFileAndTheConfiguredAddress() {
        context.withPropertyValues("RECOMMENDATION_AI_BASE_URL=http://127.0.0.1:1")
                .run(started -> {
                    assertThat(started).hasSingleBean(AiMusicSearch.class);
                    assertThat(started.getBean(AiSearchProperties.class))
                            .isEqualTo(new AiSearchProperties(
                                    "http://127.0.0.1:1",
                                    Duration.ofSeconds(2),
                                    Duration.ofSeconds(10),
                                    Duration.ofSeconds(25),
                                    Duration.ofSeconds(2),
                                    100));
                });
    }
}
