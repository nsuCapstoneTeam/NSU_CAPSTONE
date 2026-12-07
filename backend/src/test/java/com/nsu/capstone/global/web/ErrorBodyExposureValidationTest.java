package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.LazyInitializationBeanFactoryPostProcessor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@DisplayName("오류 본문 설정 기동 검사")
class ErrorBodyExposureValidationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(ErrorBodyExposureValidation.class);

    @Test
    void 스택_트레이스를_싣는_설정이면_기동에_실패한다() {
        assertStartupFails("spring.web.error.include-stacktrace", "always", "ALWAYS");
    }

    @Test
    void 예외_메시지를_싣는_설정이면_기동에_실패한다() {
        assertStartupFails("spring.web.error.include-message", "on_param", "ON_PARAM");
    }

    @Test
    void 바인딩_오류를_싣는_설정이면_기동에_실패한다() {
        assertStartupFails("spring.web.error.include-binding-errors", "always", "ALWAYS");
    }

    @Test
    void 예외_클래스_이름을_싣는_설정이면_기동에_실패한다() {
        assertStartupFails("spring.web.error.include-exception", "true", "true");
    }

    @Test
    void 설정_파일_값_그대로면_기동한다() {
        contextRunner
                .withPropertyValues(
                        "spring.web.error.include-message=never",
                        "spring.web.error.include-stacktrace=never",
                        "spring.web.error.include-binding-errors=never",
                        "spring.web.error.include-exception=false")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void 지연_초기화를_켜도_기동에_실패한다() {
        // spring.main.lazy-initialization=true일 때 SpringApplication이 더하는 후처리기를 그대로 건다
        contextRunner
                .withInitializer(context ->
                        context.addBeanFactoryPostProcessor(new LazyInitializationBeanFactoryPostProcessor()))
                .withPropertyValues("spring.web.error.include-stacktrace=always")
                .run(context -> assertThat(context).hasFailed());
    }

    private void assertStartupFails(String property, String value, String boundValue) {
        contextRunner.withPropertyValues(property + "=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(property)
                    .hasMessageContaining(boundValue);
        });
    }
}
