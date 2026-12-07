package com.nsu.capstone.music;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.global.aiserver.AiServerFixtures;
import com.zaxxer.hikari.HikariDataSource;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 운영 설정 클래스로 조립한 AI 음원 등록 호출의 서비스 토큰(ADR ai_server_auth/00 §8). */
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

    private void withClient(String token, Consumer<AudioEmbeddingClient> calls) {
        MusicConfigTest.moduleRunnerWithoutAiServerAuth(new HikariDataSource())
                .withUserConfiguration(AiServerFixtures.config())
                .withPropertyValues(
                        "music.ai-registration.base-url=" + ai.baseUrl(), "RECOMMENDATION_AI_SERVICE_TOKEN=" + token)
                .run(context -> calls.accept(context.getBean(AudioEmbeddingClient.class)));
    }

    private static void register(AudioEmbeddingClient client) {
        client.register(
                REF, VerifiedAudio.verify(CONTENT, CONTENT.length, SOURCE).orElseThrow());
    }
}
