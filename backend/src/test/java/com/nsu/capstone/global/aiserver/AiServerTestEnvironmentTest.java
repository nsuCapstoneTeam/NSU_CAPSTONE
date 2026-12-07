package com.nsu.capstone.global.aiserver;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class AiServerTestEnvironmentTest {

    /**
     * 개발자 셸의 실제 토큰을 통합 테스트가 읽으면 단언 실패 출력(가짜 AI가 받은 머리글)에 값이 남는다. 실패해도 값이 찍히지 않게 있는지만
     * 본다. 변수가 없는 환경에서도 빠짐을 잡도록 build.gradle의 줄도 확인한다.
     */
    @Test
    void test_JVM에는_AI_서비스_토큰_환경_변수를_넘기지_않는다() throws IOException {
        assertThat(System.getenv().containsKey("RECOMMENDATION_AI_SERVICE_TOKEN"))
                .isFalse();
        assertThat(System.getenv().containsKey("AI_SERVER_SERVICE_TOKEN")).isFalse();
        assertThat(Files.readString(Path.of("build.gradle")))
                .contains(
                        "environment.keySet().removeIf { it == 'RECOMMENDATION_AI_SERVICE_TOKEN' || it.startsWith('AI_SERVER_') }");
    }
}
