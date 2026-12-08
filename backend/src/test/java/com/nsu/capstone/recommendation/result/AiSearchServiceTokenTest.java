package com.nsu.capstone.recommendation.result;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.BASE64URL_TOKEN;
import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.nsu.capstone.global.aiserver.AiServerFixtures;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

/** 운영 설정 클래스로 조립한 AI 곡 검색의 서비스 토큰(ADR ai_server_auth/00 §8). */
@ExtendWith(OutputCaptureExtension.class)
class AiSearchServiceTokenTest {

    private static final UUID MUSIC_ID = UUID.fromString("0199a000-0000-7000-8000-000000000002");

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

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500})
    void 오류_응답으로_실패해도_출력과_예외_사슬에_토큰이_없다(int status, CapturedOutput output) {
        ai.respond(status, "{}");

        assertNoTokenInFailure(output);
    }

    @Test
    void 읽기_시간_초과로_실패해도_출력과_예외_사슬에_토큰이_없다(CapturedOutput output) {
        ai.reply(exchange -> FakeAiServer.stall());

        assertNoTokenInFailure(output, "recommendation.ai.read-timeout=200ms");
    }

    @Test
    void 연결이_거부돼도_출력과_예외_사슬에_토큰이_없다(CapturedOutput output) {
        assertNoTokenInFailure(output, "RECOMMENDATION_AI_BASE_URL=http://127.0.0.1:1");
    }

    @Test
    void AI가_오류_code에_토큰을_되돌려_보내도_출력에_남지_않는다(CapturedOutput output) {
        for (String token : List.of(HEX_TOKEN, BASE64URL_TOKEN)) {
            for (String echoed : List.of(token, token.substring(0, 64))) {
                ai.reset();
                ai.respond(500, "{\"code\":\"%s\",\"message\":\"%s\",\"retryable\":false}".formatted(echoed, echoed));

                Throwable failure = search(token);

                assertThat(Throwables.getStackTrace(failure)).doesNotContain(token);
            }
        }

        assertThat(output.getAll()).contains("AI code UNKNOWN").doesNotContain(HEX_TOKEN, BASE64URL_TOKEN);
    }

    @Test
    void AI가_resultVersion에_토큰을_되돌려_보내면_그_응답을_받지_않는다(CapturedOutput output) {
        for (String token : List.of(HEX_TOKEN, BASE64URL_TOKEN)) {
            ai.reset();
            ai.respond(200, """
                    {"resultVersion":"%s","results":[{"musicId":"%s","audioRevision":1,"rank":1,"musicSimilarity":50,
                    "details":null}]}""".formatted(token, MUSIC_ID));

            Throwable failure = search(token);

            assertThat(failure).isInstanceOf(BusinessException.class);
            assertThat(Throwables.getStackTrace(failure)).doesNotContain(token);
        }
        assertThat(output.getAll()).doesNotContain(HEX_TOKEN, BASE64URL_TOKEN);
    }

    @Test
    void AI가_다른_주소로_돌려보내도_따라가지_않는다() throws IOException {
        try (FakeAiServer elsewhere = new FakeAiServer()) {
            elsewhere.respond(200, "{}");
            ai.reply(exchange -> {
                exchange.getResponseHeaders().add("Location", elsewhere.baseUrl() + "/stolen");
                FakeAiServer.write(exchange, 302, "");
            });

            search(HEX_TOKEN);

            assertThat(ai.requests()).isNotEmpty();
            assertThat(elsewhere.requests()).isEmpty();
        }
    }

    @Test
    void JVM_프록시_설정이_있어도_AI_주소로_바로_보낸다() throws IOException {
        ProxySelector before = ProxySelector.getDefault();
        try (FakeAiServer proxy = new FakeAiServer()) {
            proxy.respond(401, "{}");
            ai.respond(401, "{}");
            ProxySelector.setDefault(ProxySelector.of(new InetSocketAddress(
                    InetAddress.getLoopbackAddress(),
                    URI.create(proxy.baseUrl()).getPort())));

            search(HEX_TOKEN);

            assertThat(proxy.requests()).isEmpty();
            assertThat(ai.requests())
                    .singleElement()
                    .satisfies(request -> assertThat(request.authorization()).isEqualTo("Bearer " + HEX_TOKEN));
        } finally {
            ProxySelector.setDefault(before);
        }
    }

    private void assertNoTokenInFailure(CapturedOutput output, String... properties) {
        for (String token : List.of(HEX_TOKEN, BASE64URL_TOKEN)) {
            Throwable failure = search(token, properties);

            assertThat(failure).isInstanceOf(BusinessException.class);
            assertThat(Throwables.getStackTrace(failure)).doesNotContain(token);
        }
        assertThat(output.getAll()).contains("AI 곡 검색에 실패했다").doesNotContain(HEX_TOKEN, BASE64URL_TOKEN);
    }

    /** 검색 한 번을 보내고 던진 예외를 돌려준다. */
    private Throwable search(String token, String... properties) {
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
                .withPropertyValues(properties)
                .run(started -> failure[0] = catchThrowable(() -> started.getBean(AiMusicSearch.class)
                        .search(new SearchQuery("대학 축제에 어울리는 곡", 1), List.of(song()), limit -> true)));
        return failure[0];
    }

    private static EligibleMusic song() {
        return new EligibleMusic(MUSIC_ID, 1, UUID.randomUUID(), List.of(EligibilityCondition.ACCOUNT_ACTIVE));
    }
}
