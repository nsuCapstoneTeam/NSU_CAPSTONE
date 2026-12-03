package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

@DisplayName("API 문서 켜기 값의 기동 검증")
class ApiDocsEnabledValueValidationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(OpenApiConfig.class);

    /** 공백까지 원문 그대로 들어가도록 환경 변수 property source로 준다. */
    private ApplicationContextRunner withEnvironmentVariable(String value) {
        return contextRunner.withInitializer(context -> context.getEnvironment()
                .getPropertySources()
                .addFirst(new SystemEnvironmentPropertySource(
                        "test-systemEnvironment", Map.of("SPRINGDOC_API_DOCS_ENABLED", value))));
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"false ", "", "0"})
    @DisplayName("뒤 공백이나 빈 값처럼 true나 false가 아니면 기동하지 않는다")
    void rejectsOtherValues(String value) {
        withEnvironmentVariable(value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("SPRINGDOC_API_DOCS_ENABLED")
                    .hasMessageContaining("'" + value + "'");
        });
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"false", "FALSE", "true"})
    @DisplayName("대소문자와 상관없이 true나 false면 기동한다")
    void acceptsTrueOrFalse(String value) {
        withEnvironmentVariable(value).run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("값이 없으면 기동한다")
    void acceptsMissingValue() {
        contextRunner.run(context -> assertThat(context).hasNotFailed());
    }
}
