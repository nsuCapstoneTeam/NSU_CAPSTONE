package com.nsu.capstone.recommendation.result;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.nsu.capstone.global.aiserver.AiServerFixtures;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

/** 운영 설정 클래스로 조립한 AI 곡 검색의 서비스 토큰(ADR ai_server_auth/00 §8). */
class AiSearchServiceTokenTest {

    private FakeAiServer ai;

    @BeforeEach
    void start() throws IOException {
        ai = new FakeAiServer();
    }

    @AfterEach
    void stop() {
        ai.close();
    }

    @Test
    void 토큰이_있으면_검색_요청에_Bearer_머리글을_붙인다() {
        ai.respond(401, "{}");

        search(HEX_TOKEN);

        assertThat(ai.requests())
                .singleElement()
                .satisfies(request -> assertThat(request.authorization()).isEqualTo("Bearer " + HEX_TOKEN));
    }

    /** 검색 한 번을 보내고 던진 예외를 돌려준다. */
    private Throwable search(String token) {
        Throwable[] failure = new Throwable[1];
        new ApplicationContextRunner()
                .withInitializer(started -> {
                    MutablePropertySources sources = started.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                })
                .withUserConfiguration(RecommendationAiConfig.class, AiServerFixtures.config())
                .withPropertyValues(
                        "RECOMMENDATION_AI_BASE_URL=" + ai.baseUrl(), "RECOMMENDATION_AI_SERVICE_TOKEN=" + token)
                .run(started -> failure[0] = catchThrowable(() -> started.getBean(AiMusicSearch.class)
                        .search(new SearchQuery("대학 축제에 어울리는 곡", 1), List.of(song()), limit -> true)));
        return failure[0];
    }

    private static EligibleMusic song() {
        return new EligibleMusic(
                UUID.randomUUID(), 1, UUID.randomUUID(), List.of(EligibilityCondition.ACCOUNT_ACTIVE));
    }
}
