package com.nsu.capstone.global.aiserver;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 개발자 셸의 실제 토큰을 통합 테스트가 읽으면 단언 실패 출력(가짜 AI가 받은 머리글)에 값이 남는다. 실패해도 값이 찍히지 않게 이름만 본다.
 */
class AiServerTestEnvironmentTest {

    private static final String TOKEN_NAMES = "RECOMMENDATIONAISERVICETOKEN|AISERVER.*";

    private static final Pattern GRADLE_FILTER = Pattern.compile(Pattern.quote(
                    "environment.keySet().removeIf { it.toUpperCase(Locale.ROOT).replaceAll(/[^A-Z0-9]/, '') ==~ /")
            + "([^/]+)"
            + Pattern.quote("/ }"));

    @Test
    void test_JVM에는_AI_서비스_토큰_환경_변수를_넘기지_않는다() {
        assertThat(System.getenv().keySet().stream()
                        .filter(name -> normalize(name).matches(TOKEN_NAMES)))
                .isEmpty();
    }

    /** 변수가 없는 환경(CI)에서도 잡도록 build.gradle에 적힌 패턴을 읽어 이름에 적용한다. */
    @Test
    void build_gradle은_Spring이_읽는_토큰_표기를_지우고_다른_변수는_남긴다() throws IOException {
        Matcher filter = GRADLE_FILTER.matcher(Files.readString(Path.of("build.gradle")));
        assertThat(filter.find()).isTrue();
        Predicate<String> removed = name -> normalize(name).matches(filter.group(1));

        assertThat(List.of(
                        "RECOMMENDATION_AI_SERVICE_TOKEN",
                        "AI_SERVER_SERVICE_TOKEN",
                        "AISERVER_SERVICETOKEN",
                        "aiserver_servicetoken",
                        "ai-server.service-token"))
                .allMatch(removed);
        assertThat(List.of("RECOMMENDATION_AI_BASE_URL", "MUSIC_STORAGE_BUCKET", "PATH"))
                .noneMatch(removed);
    }

    private static String normalize(String name) {
        return name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }
}
