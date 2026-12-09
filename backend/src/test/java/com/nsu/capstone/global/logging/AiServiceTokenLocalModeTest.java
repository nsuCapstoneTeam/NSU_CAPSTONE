package com.nsu.capstone.global.logging;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.BASE64URL_TOKEN;
import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * ADR ai_server_auth/00 §8.1: 로컬 로그 모드는 JDK의 헤더 로그를 막는 장치를 끄므로(JdkHttpClientLogTest의 양성 대조) 서비스 토큰과 함께
 * 쓰지 않는다.
 */
class AiServiceTokenLocalModeTest {

    static Stream<String> tokens() {
        return Stream.of(HEX_TOKEN, BASE64URL_TOKEN);
    }

    @ParameterizedTest
    @MethodSource("tokens")
    void 로컬_로그_모드에서_토큰을_주면_시작하지_않고_출력에_토큰이_없다(String token) throws Exception {
        ForkedJvm.Result result = ForkedJvm.run(
                List.of(),
                Map.of("LOG_LOCAL_MODE", "true", "LOG_FORMAT", "", "RECOMMENDATION_AI_SERVICE_TOKEN", token),
                "ai-server");

        assertThat(result.exitCode()).as("종료 코드. 출력: %s", result.output()).isNotZero();
        assertThat(result.output())
                .contains("로컬 로그 모드에서는 AI 서버 서비스 토큰을 쓰지 않는다. LOG_LOCAL_MODE나 RECOMMENDATION_AI_SERVICE_TOKEN 중 하나를 비운다")
                .doesNotContain(token, ForkedMain.STARTED);
    }

    @Test
    void 로컬_로그_모드라도_토큰이_없으면_시작한다() throws Exception {
        ForkedJvm.Result result =
                ForkedJvm.run(List.of(), Map.of("LOG_LOCAL_MODE", "true", "LOG_FORMAT", ""), "ai-server");

        assertThat(result.exitCode()).as("종료 코드. 출력: %s", result.output()).isZero();
        assertThat(result.output()).contains(ForkedMain.STARTED);
    }
}
