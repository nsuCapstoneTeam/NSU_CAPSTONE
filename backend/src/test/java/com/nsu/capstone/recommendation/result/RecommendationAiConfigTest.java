package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.global.aiserver.AiServerAuth;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

class RecommendationAiConfigTest {

    /** 실행 환경에 RECOMMENDATION_AI_BASE_URL이 있어도 같은 결과가 나오게 환경변수와 시스템 속성을 뺀다. */
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(started -> {
                MutablePropertySources sources = started.getEnvironment().getPropertySources();
                sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
            })
            .withUserConfiguration(RecommendationAiConfig.class)
            .withBean(AiServerAuth.class, AiServerAuth::withoutToken);

    @Test
    void refusesToStartWithoutTheAiServerAddress() {
        context.run(started -> assertThat(started).getFailure().hasStackTraceContaining("recommendation.ai.base-url"));
    }

    @Test
    void refusesToStartWhenTheInstantSearchLimitIsBelowOne() {
        context.withPropertyValues(
                        "RECOMMENDATION_AI_BASE_URL=http://127.0.0.1:1", "recommendation.instant.max-concurrent=0")
                .run(started -> assertThat(started)
                        .getFailure()
                        .hasStackTraceContaining("recommendation.instant.max-concurrent"));
    }

    @Test
    void acceptsAPlainHttpRemoteAddressWithoutAServiceToken() {
        context.withPropertyValues("RECOMMENDATION_AI_BASE_URL=http://ai.example.invalid:8000")
                .run(started -> assertThat(started).hasSingleBean(AiMusicSearch.class));
    }

    @Test
    void readsThePlaybackTokenKeyFromItsEnvironmentVariableAndLeavesItEmptyWithoutOne() {
        context.withPropertyValues("RECOMMENDATION_AI_BASE_URL=http://127.0.0.1:1")
                .run(started -> assertThat(
                                started.getBean(InstantSearchProperties.class).playbackTokenSecret())
                        .isEmpty());
        context.withPropertyValues(
                        "RECOMMENDATION_AI_BASE_URL=http://127.0.0.1:1", "MUSIC_PLAYBACK_TOKEN_SECRET=a2V5LWZvci10ZXN0")
                .run(started -> assertThat(
                                started.getBean(InstantSearchProperties.class).playbackTokenSecret())
                        .isEqualTo("a2V5LWZvci10ZXN0"));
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
