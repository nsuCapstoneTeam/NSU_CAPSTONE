package com.nsu.capstone.music;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.BASE64URL_TOKEN;
import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.global.aiserver.AiServerFixtures;
import com.zaxxer.hikari.HikariDataSource;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 운영 설정 클래스로 조립한 AI 음원 등록 호출의 서비스 토큰(ADR ai_server_auth/00 §8). */
@ExtendWith(OutputCaptureExtension.class)
class AudioEmbeddingServiceTokenTest {

    private static final byte[] CONTENT = "원본 음원".getBytes(UTF_8);

    private static final Sha256 SOURCE = Sha256.of(CONTENT);

    private static final Sha256 PROFILE = new Sha256("cd".repeat(32));

    private static final RevisionRef REF = new RevisionRef(UUID.fromString("0199a000-0000-7000-8000-000000000001"), 3);

    private final FakeAudioAi ai = new FakeAudioAi();

    @AfterEach
    void stop() {
        ai.close();
    }

    @Test
    void 토큰이_있으면_등록_상태_ACTIVE_요청에_Bearer_머리글을_붙인다() {
        ai.answer(201, "{}");
        ai.answer(404, "");
        ai.answer(204, "");

        withClient(HEX_TOKEN, client -> {
            register(client);
            client.status(REF, PROFILE);
            client.notifyActive(REF, PROFILE);
        });

        assertThat(ai.requests)
                .extracting(
                        request -> request.method() + " " + request.headers().getFirst("Authorization"))
                .containsExactly("PUT Bearer " + HEX_TOKEN, "GET Bearer " + HEX_TOKEN, "PUT Bearer " + HEX_TOKEN);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500})
    void 오류_응답을_받아도_관찰_결과와_출력에_토큰이_없다(int status, CapturedOutput output) {
        for (String token : List.of(HEX_TOKEN, BASE64URL_TOKEN)) {
            ai.answer(status, "{}");
            ai.answer(status, "{}");
            ai.answer(status, "{}");

            assertThat(observe(token)).hasSize(3).noneMatch(observed -> observed.contains(token));
        }
        assertThat(output.getAll())
                .contains("AI 음원 서버가 실패 응답을 보냈다", "status=" + status)
                .doesNotContain(HEX_TOKEN, BASE64URL_TOKEN);
    }

    @Test
    void 읽기_시간_초과에도_관찰_결과와_출력에_토큰이_없다(CapturedOutput output) {
        for (int call = 0; call < 3; call++) {
            ai.answer(exchange -> pause());
        }

        assertThat(observe(
                        HEX_TOKEN,
                        "music.ai-registration.register.read-timeout=200ms",
                        "music.ai-registration.status.read-timeout=200ms"))
                .hasSize(3)
                .noneMatch(observed -> observed.contains(HEX_TOKEN));
        assertThat(output.getAll()).doesNotContain(HEX_TOKEN);
    }

    @Test
    void 연결이_거부돼도_관찰_결과와_출력에_토큰이_없다(CapturedOutput output) {
        assertThat(observe(BASE64URL_TOKEN, "music.ai-registration.base-url=http://127.0.0.1:1"))
                .hasSize(3)
                .noneMatch(observed -> observed.contains(BASE64URL_TOKEN));
        assertThat(output.getAll()).doesNotContain(BASE64URL_TOKEN);
    }

    @Test
    void AI가_글자_칸에_토큰을_되돌려_보내도_관찰_결과와_출력에_남지_않는다(CapturedOutput output) {
        for (String token : List.of(HEX_TOKEN, BASE64URL_TOKEN)) {
            for (String echoed : List.of(token, token.substring(0, 64))) {
                String fields =
                        "\"code\":\"%s\",\"reason\":\"%s\",\"requestId\":\"%s\"".formatted(echoed, echoed, echoed);
                ai.answer(
                        422,
                        "{\"code\":\"INVALID_AUDIO_INPUT\",\"retryable\":false,\"reason\":\"%s\",\"requestId\":\"%s\"}"
                                .formatted(echoed, echoed));
                ai.answer(
                        200,
                        "{\"state\":\"failed\",\"retryable\":false,\"failure\":{\"kind\":\"input\",\"reason\":\"%s\"},\"requestId\":\"%s\"}"
                                .formatted(echoed, echoed));
                ai.answer(400, "{" + fields + "}");

                List<String> observed = observe(token);

                assertThat(observed.subList(0, 2)).allMatch(value -> value.contains("InputRejected"));
                assertThat(observed).noneMatch(value -> value.contains(token));
            }
        }
        assertThat(output.getAll()).contains("AI 음원 서버가 실패 응답을 보냈다").doesNotContain(HEX_TOKEN, BASE64URL_TOKEN);
    }

    @Test
    void AI가_다른_주소로_돌려보내도_따라가지_않는다() {
        try (FakeAudioAi elsewhere = new FakeAudioAi()) {
            for (int call = 0; call < 3; call++) {
                ai.answer(302, Map.of("Location", elsewhere.baseUrl() + "/stolen"), "");
            }

            observe(HEX_TOKEN);

            assertThat(ai.requests).hasSize(3);
            assertThat(elsewhere.requests).isEmpty();
        }
    }

    @Test
    void JVM_프록시_설정이_있어도_AI_주소로_바로_보낸다() {
        ProxySelector before = ProxySelector.getDefault();
        try (FakeAudioAi proxy = new FakeAudioAi()) {
            ProxySelector.setDefault(ProxySelector.of(new InetSocketAddress(
                    InetAddress.getLoopbackAddress(),
                    URI.create(proxy.baseUrl()).getPort())));

            observe(HEX_TOKEN);

            assertThat(proxy.requests).isEmpty();
            assertThat(ai.requests)
                    .extracting(request ->
                            request.method() + " " + request.headers().getFirst("Authorization"))
                    .containsExactly("PUT Bearer " + HEX_TOKEN, "GET Bearer " + HEX_TOKEN, "PUT Bearer " + HEX_TOKEN);
        } finally {
            ProxySelector.setDefault(before);
        }
    }

    @Test
    void 등록이_꺼져_있으면_원격_http_등록_주소가_남아_있어도_뜬다() {
        registrationRunner(HEX_TOKEN)
                .withPropertyValues(
                        "music.ai-registration.enabled=false",
                        "music.ai-registration.base-url=http://ai.example.test:8000")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void 등록이_켜져_있으면_원격_http_등록_주소로는_뜨지_않는다() {
        registrationRunner(HEX_TOKEN)
                .withPropertyValues("music.ai-registration.base-url=http://ai.example.test:8000")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("music.ai-registration.base-url")
                        .hasMessageContaining("https"));
    }

    /** 주소를 검사하지 않았으므로 토큰을 어디로도 보내지 않는다. */
    @Test
    void 등록이_꺼져_있으면_Authorization_머리글을_붙이지_않는다() {
        ai.answer(201, "{}");

        withClient(HEX_TOKEN, AudioEmbeddingServiceTokenTest::register, "music.ai-registration.enabled=false");

        assertThat(ai.requests)
                .singleElement()
                .satisfies(request ->
                        assertThat(request.headers().getFirst("Authorization")).isNull());
    }

    /** 등록, 상태 조회, ACTIVE 통지를 한 번씩 보내고 돌려받은 값을 글자로 모은다. */
    private List<String> observe(String token, String... properties) {
        List<String> observed = new ArrayList<>();
        withClient(
                token,
                client -> {
                    observed.add(register(client).toString());
                    observed.add(client.status(REF, PROFILE).toString());
                    observed.add(client.notifyActive(REF, PROFILE).toString());
                },
                properties);
        return observed;
    }

    private static void pause() {
        try {
            Thread.sleep(1_000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void withClient(String token, Consumer<AudioEmbeddingClient> calls, String... properties) {
        registrationRunner(token)
                .withPropertyValues("music.ai-registration.base-url=" + ai.baseUrl())
                .withPropertyValues(properties)
                .run(context -> calls.accept(context.getBean(AudioEmbeddingClient.class)));
    }

    /** 음원 등록을 켠 곡 모듈. 켜려면 저장소가 있어야 해서 저장소는 대역이다. */
    private static ApplicationContextRunner registrationRunner(String token) {
        HikariDataSource pool = new HikariDataSource();
        pool.setMaximumPoolSize(10);
        return MusicConfigTest.moduleRunnerWithoutAiServerAuth(pool)
                .withUserConfiguration(AiServerFixtures.config())
                .withBean(
                        "storeDouble",
                        PrivateObjectStore.class,
                        RecordingObjectStore::new,
                        definition -> definition.setPrimary(true))
                .withPropertyValues(
                        "music.storage.enabled=true",
                        "music.storage.bucket=nsu221-test",
                        "music.ai-registration.enabled=true",
                        "RECOMMENDATION_AI_SERVICE_TOKEN=" + token);
    }

    private static AudioEmbeddingClient.RegisterReply register(AudioEmbeddingClient client) {
        return client.register(
                REF, VerifiedAudio.verify(CONTENT, CONTENT.length, SOURCE).orElseThrow());
    }
}
