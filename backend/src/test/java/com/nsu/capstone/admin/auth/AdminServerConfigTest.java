package com.nsu.capstone.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.env.MapPropertySource;

/** 관리자 포트 설정의 시작 검사(계약 12 §1.1, ADR admin_system/00 4번). */
@ExtendWith(OutputCaptureExtension.class)
class AdminServerConfigTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(AdminServerConfig.class);

    @ParameterizedTest
    @CsvSource({"0.0.0.0, true", "192.168.0.10, true", "127.0.0.1, false", "'::1', false", "localhost, false"})
    void 루프백이_아닌_관리자_주소는_시작할_때_WARN을_남긴다(String address, boolean warns, CapturedOutput output) {
        runner.withPropertyValues("admin.server.port=18081", "admin.server.address=" + address)
                .run(context -> assertThat(context).hasNotFailed());

        assertThat(output.getAll().lines().filter(line -> line.contains("관리자 포트가 루프백이 아닌 주소에 열린다")))
                .hasSize(warns ? 1 : 0);
    }

    @Test
    void 관리자_포트를_설정하지_않으면_커넥터를_더하지_않는다() {
        runner.run(context -> {
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();
            @SuppressWarnings("unchecked")
            WebServerFactoryCustomizer<TomcatServletWebServerFactory> customizer =
                    context.getBean("adminConnector", WebServerFactoryCustomizer.class);

            customizer.customize(factory);

            assertThat(factory.getAdditionalConnectors()).isEmpty();
        });
    }

    /** `server.port=-1`로 HTTP를 끈 프로세스(시드)가 서버가 쓰는 관리자 포트를 열면 포트 충돌로 시작하지 못한다. */
    @Test
    void HTTP를_끈_프로세스는_관리자_커넥터를_더하지_않는다() {
        runner.withPropertyValues("server.port=-1", "admin.server.port=18081").run(context -> {
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();
            @SuppressWarnings("unchecked")
            WebServerFactoryCustomizer<TomcatServletWebServerFactory> customizer =
                    context.getBean("adminConnector", WebServerFactoryCustomizer.class);

            customizer.customize(factory);

            assertThat(factory.getAdditionalConnectors()).isEmpty();
        });
    }

    /** 빈 환경변수가 주소를 비워도 모든 인터페이스에 열리면 안 된다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void 관리자_주소가_비어_있으면_루프백이다(String address) {
        runner.withPropertyValues("admin.server.port=18081", "admin.server.address=" + address)
                .run(context -> assertThat(
                                context.getBean(AdminServerProperties.class).address())
                        .isEqualTo("127.0.0.1"));
    }

    /** Tomcat이 호스트 이름을 다시 해석하면 검사한 주소와 다른 곳에 열 수 있고, 해석에 실패하면 모든 인터페이스에 연다. */
    @Test
    void 커넥터에는_검사한_IP_주소를_넣는다() throws UnknownHostException {
        String resolved = InetAddress.getByName("localhost").getHostAddress();

        runner.withPropertyValues("admin.server.port=18081", "admin.server.address=localhost")
                .run(context -> {
                    TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();
                    @SuppressWarnings("unchecked")
                    WebServerFactoryCustomizer<TomcatServletWebServerFactory> customizer =
                            context.getBean("adminConnector", WebServerFactoryCustomizer.class);

                    customizer.customize(factory);

                    // 호스트 이름 없이 `/IP`로 적히면 Tomcat이 받은 값이 IP 주소다
                    assertThat(factory.getAdditionalConnectors())
                            .singleElement()
                            .extracting(connector -> String.valueOf(connector.getProperty("address")))
                            .isEqualTo("/" + resolved);
                });
    }

    /** 해석할 수 없는 주소는 Tomcat이 버리고 모든 인터페이스에 연다. 값을 다듬지 않고 시작을 거절한다(계약 12 §1.1). */
    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1 ", "'127.0.0.1'", "nsu-admin.invalid"})
    void 해석할_수_없는_관리자_주소면_앱이_시작하지_않는다(String address) {
        // withPropertyValues는 값의 앞뒤 공백을 지우므로 속성 소스를 직접 더한다
        Map<String, Object> properties = Map.of("admin.server.port", "18081", "admin.server.address", address);

        runner.withInitializer(context -> context.getEnvironment()
                        .getPropertySources()
                        .addFirst(new MapPropertySource("관리자 주소", properties)))
                .run(context ->
                        assertThat(context).getFailure().hasStackTraceContaining("admin.server.address를 해석할 수 없다"));
    }

    @ParameterizedTest
    @CsvSource({"9000, 9000", "'', 8080"})
    void 공개_포트와_같은_관리자_포트면_앱이_시작하지_않는다(String serverPort, String adminPort) {
        ApplicationContextRunner configured = runner.withPropertyValues("admin.server.port=" + adminPort);
        if (!serverPort.isEmpty()) {
            configured = configured.withPropertyValues("server.port=" + serverPort);
        }

        configured.run(context ->
                assertThat(context).getFailure().hasStackTraceContaining("admin.server.port는 server.port와 달라야 한다"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "65536"})
    void 범위_밖_관리자_포트면_앱이_시작하지_않는다(String port) {
        runner.withPropertyValues("admin.server.port=" + port)
                .run(context ->
                        assertThat(context).getFailure().hasStackTraceContaining("admin.server.port는 1~65535여야 한다"));
    }
}
