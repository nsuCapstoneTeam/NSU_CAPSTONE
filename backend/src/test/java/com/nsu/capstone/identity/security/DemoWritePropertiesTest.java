package com.nsu.capstone.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;

@ExtendWith(OutputCaptureExtension.class)
class DemoWritePropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DemoWriteProperties.class)
    static class Config {}

    private static List<String> bound(String... arguments) {
        try (var context = new SpringApplicationBuilder(Config.class)
                .web(WebApplicationType.NONE)
                .run(arguments)) {
            return context.getBean(DemoWriteProperties.class).allowedEmails();
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", ",", " , "})
    void 설정이_없거나_비면_아무도_허용하지_않는다(String value) {
        String[] arguments = value == null ? new String[0] : new String[] {"--app.demo-write.allowed-emails=" + value};

        assertThat(bound(arguments)).isEmpty();
    }

    @Test
    void 앞뒤_공백과_대문자를_없애고_빈_원소와_중복을_버린다() {
        assertThat(
                        bound(
                                "--app.demo-write.allowed-emails= Team+Demo-01@Example.com ,,team+demo-01@example.com,b@x.com,"))
                .containsExactly("team+demo-01@example.com", "b@x.com");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "sentinel-no-at",
                "@sentinel.com",
                "sentinel@",
                "sentinel @x.com",
                "a@sentinel@x.com",
                "sentinel@.example.com",
                "sentinel..seed@example.com"
            })
    void 이메일_모양이_아닌_값은_기동에_실패하고_출력에_그_값이_없다(String value, CapturedOutput output) {
        assertThatThrownBy(() -> bound("--app.demo-write.allowed-emails=ok@x.com," + value))
                .satisfies(failure -> assertThat(causeChain(failure))
                        .contains("app.demo-write.allowed-emails", "2번째")
                        .doesNotContain("sentinel"));
        assertThat(output.getAll()).contains("app.demo-write").doesNotContain("sentinel");
    }

    private static String causeChain(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            text.append(cause).append(Arrays.toString(cause.getSuppressed())).append('\n');
        }
        return text.toString();
    }
}
