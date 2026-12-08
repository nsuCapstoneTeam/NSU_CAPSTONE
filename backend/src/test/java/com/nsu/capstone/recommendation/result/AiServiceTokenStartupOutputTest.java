package com.nsu.capstone.recommendation.result;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.BASE64URL_TOKEN;
import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import com.nsu.capstone.global.aiserver.AiServerFixtures;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 서비스 토큰 설정으로 앱을 띄울 때 실제 콘솔 출력(ADR ai_server_auth/00 §4·§8). 로컬 평문과 배포 JSON(logstash) 두 형식을 모두 본다.
 * 배포 JSON은 예외 메시지를 지우므로(ADR logging/00 Decision 7-4) 멈춘 이유가 로그 문장에 있어야 한다.
 * 평문은 로컬 로그 모드에서만 나오고, 로컬 로그 모드는 토큰과 함께 쓸 수 없다(§8.1).
 */
@ExtendWith(OutputCaptureExtension.class)
class AiServiceTokenStartupOutputTest {

    private static final String SET_MESSAGE = "AI 서버 서비스 토큰을 설정했다. AI 요청마다 Authorization 머리글을 붙인다";

    private static final String MISSING_MESSAGE =
            "AI 서버 서비스 토큰이 없다. AI 요청에 Authorization 머리글을 붙이지 않는다." + " 시연 서버라면 RECOMMENDATION_AI_SERVICE_TOKEN을 넣는다";

    private final Map<String, Level> levelsBefore = new HashMap<>();

    private Thread.UncaughtExceptionHandler defaultHandlerBefore;

    @BeforeEach
    void snapshotGlobalState() {
        defaultHandlerBefore = Thread.getDefaultUncaughtExceptionHandler();
        loggers().forEach(logger -> levelsBefore.put(logger.getName(), logger.getLevel()));
    }

    /** 앱을 같은 JVM에서 띄우면 기본 예외 처리기와 로거 레벨이 바뀐다. 뒤에 도는 테스트에 번지지 않게 되돌린다. */
    @AfterEach
    void restoreGlobalState() {
        Thread.setDefaultUncaughtExceptionHandler(defaultHandlerBefore);
        // 스냅샷에 없는 로거는 null이 되어 부모 레벨을 따른다.
        loggers().forEach(logger -> logger.setLevel(levelsBefore.get(logger.getName())));
    }

    private static List<Logger> loggers() {
        return ((LoggerContext) LoggerFactory.getILoggerFactory()).getLoggerList();
    }

    @Test
    void 토큰이_있으면_값_없는_INFO_한_줄을_남긴다(CapturedOutput output) {
        for (String token : new String[] {HEX_TOKEN, BASE64URL_TOKEN}) {
            start("logstash", token).close();
        }

        assertThat(output.getAll())
                .contains("INFO", SET_MESSAGE)
                .doesNotContain(MISSING_MESSAGE, HEX_TOKEN, BASE64URL_TOKEN);
    }

    @ParameterizedTest
    @CsvSource({"''", "logstash"})
    void 토큰이_없으면_WARN_한_줄을_남긴다(String format, CapturedOutput output) {
        start(format, "").close();

        assertThat(output.getAll()).contains("WARN", MISSING_MESSAGE).doesNotContain(SET_MESSAGE);
    }

    @ParameterizedTest
    @CsvSource({"''", "logstash"})
    void 형식이_틀린_토큰의_기동_실패_출력에는_속성_이름만_있다(String format, CapturedOutput output) {
        for (String token : new String[] {HEX_TOKEN + " ", BASE64URL_TOKEN + "!", "ShortFakeMarker-9xQz"}) {
            assertThatThrownBy(() -> start(format, token)).isInstanceOf(Exception.class);
        }

        assertThat(output.getAll())
                .contains("ai-server.service-token")
                .doesNotContain(HEX_TOKEN, BASE64URL_TOKEN, "ShortFakeMarker-9xQz");
    }

    @Test
    void 토큰이_있는데_AI_주소가_원격_http면_배포_출력에_속성_이름이_있고_토큰은_없다(CapturedOutput output) {
        assertThatThrownBy(() ->
                        start("logstash", HEX_TOKEN, "--recommendation.ai.base-url=http://ai.example.invalid:8000"))
                .isInstanceOf(Exception.class);

        assertThat(output.getAll())
                .contains("\"message\":\"Application run failed\"", "recommendation.ai.base-url", "https")
                .doesNotContain(HEX_TOKEN);
    }

    @Test
    void 토큰은_맞고_다른_AI_속성이_틀린_기동_실패_출력에도_토큰은_없다(CapturedOutput output) {
        assertThatThrownBy(() -> start("logstash", BASE64URL_TOKEN, "--recommendation.ai.result-limit=0"))
                .isInstanceOf(Exception.class);

        assertThat(output.getAll()).contains("recommendation.ai.result-limit").doesNotContain(BASE64URL_TOKEN);
    }

    private static ConfigurableApplicationContext start(String format, String token, String... properties) {
        SpringApplication application = new SpringApplication(RecommendationAiConfig.class, AiServerFixtures.config());
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setRegisterShutdownHook(false);
        List<String> arguments = new ArrayList<>(List.of(
                "--logging.structured.format.console=" + format,
                "--nsu.logging.local-mode=" + format.isEmpty(),
                "--ai-server.service-token=" + token,
                "--recommendation.ai.base-url=http://127.0.0.1:1"));
        // 뒤에 오는 같은 이름의 값이 앞의 값을 대신하지 않고 합쳐지므로, 덮어쓰는 인자는 앞의 것을 뺀다.
        for (String property : properties) {
            String name = property.substring(0, property.indexOf('=') + 1);
            arguments.removeIf(argument -> argument.startsWith(name));
            arguments.add(property);
        }
        return application.run(arguments.toArray(String[]::new));
    }
}
