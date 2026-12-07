package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.logging.LogCapture;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.catalina.Context;
import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.error.BasicErrorController;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.http.server.PathContainer;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ADR authentication/03: 인증 전에 거절된 요청도 ERROR 디스패치에서 원래 상태를 돌려받는다.
 * 방화벽·Tomcat·인증 전 필터의 거절은 실제 Tomcat에서만 ERROR 디스패치로 이어지므로 RANDOM_PORT로 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({
    ErrorDispatchStatusTomcatIntegrationTest.PreAuthenticationProbeConfig.class,
    ErrorDispatchStatusTomcatIntegrationTest.SendErrorController.class
})
class ErrorDispatchStatusTomcatIntegrationTest extends EventIntegrationTestBase {

    /** 인증 전 필터가 던지는 예외를 재현하는 경로(아래 테스트용 필터). */
    /** 인증이 필요한 경로(anyRequest().authenticated())에 둔 테스트용 컨트롤러. 인증을 지난 뒤 sendError(418)로 끝낸다. */
    private static final String SEND_ERROR_AFTER_AUTHENTICATION = "/api/v1/test-nsu217/send-error";

    private static final String PRE_AUTHENTICATION_FAILURE = "/test/nsu217/pre-authentication-failure";

    /** 인증 전 필터의 예외 메시지에 넣어, 응답 본문에 새지 않는지 확인하는 표지 문자열. */
    private static final String FAILURE_MARKER = "nsu217-failure-marker";

    /** 이 헤더가 있는 요청은 ERROR 디스패치에서 테스트용 필터가 오류 응답 만들기 실패를 흉내 낸다. */
    private static final String FAILURE_INJECTION_HEADER = "X-Nsu217-Failure-Injection";

    private static final String REQUEST_ID_FILTER = "com.nsu.capstone.global.logging.RequestIdFilter";

    private static final String ERROR_DISPATCH_STATUS_FILTER = "com.nsu.capstone.global.web.ErrorDispatchStatusFilter";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Pattern COMPLETION_LINE = Pattern.compile("요청 처리 완료: \\S+ (\\S+) -> (\\d{3}) ");

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    @Autowired
    ApplicationContext applicationContext;

    @Test
    void 경로에_세미콜론이_든_요청은_토큰_없이_400이다() throws IOException {
        RawSocket.Response response = RawSocket.send(port, RawSocket.request("GET", "/api/v1/me/events;x=1"));

        assertThat(response.status()).isEqualTo(400);
    }

    @Test
    void 경로에_세미콜론이_든_요청은_토큰을_붙여도_400이다() throws IOException {
        RawSocket.Response response = RawSocket.send(
                port, RawSocket.request("GET", "/api/v1/me/events;x=1").header("Authorization", bearer(partner)));

        assertThat(response.status()).isEqualTo(400);
    }

    @ParameterizedTest(name = "토큰 있음={0}")
    @ValueSource(booleans = {false, true})
    void 비표준_메서드는_토큰_유무와_상관없이_400이다(boolean withToken) throws IOException {
        RawSocket.Response response =
                RawSocket.send(port, withAuthorization(RawSocket.request("FOO", "/api/v1/me/events"), withToken));

        assertThat(response.status()).isEqualTo(400);
    }

    @ParameterizedTest(name = "토큰 있음={0}")
    @ValueSource(booleans = {false, true})
    void TRACE는_토큰_유무와_상관없이_405다(boolean withToken) throws IOException {
        RawSocket.Response response =
                RawSocket.send(port, withAuthorization(RawSocket.request("TRACE", "/api/v1/me/events"), withToken));

        assertThat(response.status()).isEqualTo(405);
    }

    @ParameterizedTest(name = "토큰 있음={0}")
    @ValueSource(booleans = {false, true})
    void 인증_전_필터의_예외는_토큰_유무와_상관없이_500이다(boolean withToken) throws IOException {
        RawSocket.Response response = RawSocket.send(
                port, withAuthorization(RawSocket.request("GET", PRE_AUTHENTICATION_FAILURE), withToken));

        assertThat(response.status()).isEqualTo(500);
    }

    @Test
    void 오류_본문은_Boot_기본_네_키뿐이고_요청_ID_헤더가_있다() throws IOException {
        RawSocket.Response response = RawSocket.send(port, RawSocket.request("GET", "/api/v1/me/events;x=1"));

        JsonNode body = JSON.readTree(response.bodyText());
        assertThat(body.propertyNames())
                .as("본문 키(message·trace·exception·errors 없음)")
                .containsExactlyInAnyOrder("timestamp", "status", "error", "path");
        assertThat(response.header("X-Request-Id")).as("응답의 X-Request-Id").isNotBlank();
    }

    @Test
    void 인증_전_필터의_예외_메시지는_응답_본문에_없다() throws IOException {
        RawSocket.Response response = RawSocket.send(port, RawSocket.request("GET", PRE_AUTHENTICATION_FAILURE));

        assertThat(response.bodyText()).doesNotContain(FAILURE_MARKER);
    }

    @Test
    void Accept가_text_html이면_HTML이고_요청_주소에_넣은_값이_본문에_없다() throws IOException {
        RawSocket.Response response = RawSocket.send(
                port,
                RawSocket.request("GET", "/api/v1/me/events;marker=nsu217-path-marker")
                        .header("Accept", "text/html"));

        assertThat(response.header("Content-Type")).startsWith("text/html");
        assertThat(response.bodyText()).doesNotContain("nsu217-path-marker");
    }

    @ParameterizedTest(name = "{0} {1} Authorization={2} -> {3}")
    @CsvSource({
        "GET, /api/v1/me/events;x=1, none, 400, true",
        "GET, /api/v1/me/events;x=1, valid, 400, true",
        "FOO, /api/v1/me/events, none, 400, true",
        "GET, /api/v1/me/events, c1, 400, true",
        "GET, /test/nsu217/pre-authentication-failure, none, 500, true",
        "TRACE, /api/v1/me/events, none, 405, false"
    })
    void 디스패치마다_완료_줄이_하나씩_남고_상태가_최종_응답_상태와_같다(
            String method, String path, String authorization, int expectedStatus, boolean passesRequestDispatch)
            throws IOException {
        RawSocket.Request request = RawSocket.request(method, path);
        if ("valid".equals(authorization)) {
            request = request.header("Authorization", bearer(partner));
        } else if ("c1".equals(authorization)) {
            request = request.header("Authorization", "Bearer x\u0085");
        }
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response = RawSocket.send(port, request);
            String requestId = response.header("X-Request-Id");

            List<String> completionLines = capture.lines().stream()
                    .filter(line -> line.contains(requestId) && line.contains("요청 처리 완료"))
                    .map(ErrorDispatchStatusTomcatIntegrationTest::completionPathAndStatus)
                    .toList();
            String errorDispatchLine = "/error -> " + expectedStatus;
            assertThat(response.status()).as("응답 상태").isEqualTo(expectedStatus);
            assertThat(completionLines)
                    .as("이 요청의 완료 줄(REQUEST 디스패치, ERROR 디스패치 순)")
                    .containsExactlyElementsOf(
                            passesRequestDispatch
                                    ? List.of("UNMATCHED -> " + expectedStatus, errorDispatchLine)
                                    : List.of(errorDispatchLine));
        }
    }

    @ParameterizedTest(name = "토큰 있음={0}")
    @ValueSource(booleans = {false, true})
    void 경로_매개변수의_잘못된_퍼센트_인코딩은_500이고_본문이_없으며_ERROR_로그는_필터_한_줄뿐이다(boolean withToken) throws IOException {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response = RawSocket.send(
                    port, withAuthorization(RawSocket.request("GET", "/api/v1/me/events;x=%ZZ"), withToken));

            assertThat(response.status()).isEqualTo(500);
            assertThat(response.body()).as("본문 바이트").isEmpty();
            assertThat(errorAndWarnLoggers(capture, response.header("X-Request-Id")))
                    .as("이 요청의 ERROR·WARN 로그를 남긴 로거")
                    .containsExactly("ERROR " + REQUEST_ID_FILTER);
        }
    }

    @ParameterizedTest(name = "토큰 있음={0}")
    @ValueSource(booleans = {false, true})
    void 같은_주소의_TRACE는_405이고_본문이_없으며_ERROR_WARN_로그가_없다(boolean withToken) throws IOException {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response = RawSocket.send(
                    port, withAuthorization(RawSocket.request("TRACE", "/api/v1/me/events;x=%ZZ"), withToken));

            assertThat(response.status()).isEqualTo(405);
            assertThat(response.body()).as("본문 바이트").isEmpty();
            assertThat(errorAndWarnLoggers(capture, response.header("X-Request-Id")))
                    .as("이 요청의 ERROR·WARN 로그를 남긴 로거")
                    .isEmpty();
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"GET, 500", "TRACE, 405"})
    void 앞_조각에_잘못된_경로_매개변수가_든_주소도_원래_상태이고_본문이_없다(String method, int expectedStatus) throws IOException {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response = RawSocket.send(port, RawSocket.request(method, "/api/v1/me;x=%ZZ/events"));

            assertThat(response.status()).isEqualTo(expectedStatus);
            assertThat(response.body()).as("본문 바이트").isEmpty();
            assertThat(errorAndWarnLoggers(capture, response.header("X-Request-Id")))
                    .as("이 요청의 ERROR·WARN 로그를 남긴 로거")
                    .hasSize("GET".equals(method) ? 1 : 0)
                    .allMatch(logger -> logger.endsWith(REQUEST_ID_FILTER));
        }
    }

    @ParameterizedTest(name = "{0} {1} 원래 {2}, 주입 {3}")
    @CsvSource({
        "TRACE, /api/v1/me/events, 405, send-error",
        "TRACE, /api/v1/me/events, 405, set-status",
        "GET, /test/nsu217/pre-authentication-failure, 500, send-error",
        "GET, /test/nsu217/pre-authentication-failure, 500, set-status",
        "TRACE, /api/v1/me/events, 405, reset",
        "TRACE, /api/v1/me/events, 405, redirect",
        "GET, /test/nsu217/pre-authentication-failure, 500, reset",
        "GET, /test/nsu217/pre-authentication-failure, 500, redirect",
        "TRACE, /api/v1/me/events, 405, redirect-status",
        "TRACE, /api/v1/me/events, 405, redirect-clear-buffer",
        "TRACE, /api/v1/me/events, 405, redirect-status-clear-buffer",
        "GET, /test/nsu217/pre-authentication-failure, 500, redirect-status",
        "GET, /test/nsu217/pre-authentication-failure, 500, redirect-clear-buffer",
        "GET, /test/nsu217/pre-authentication-failure, 500, redirect-status-clear-buffer"
    })
    void 오류_응답을_만들다_상태를_바꾸려_해도_최종_상태는_원래_상태이고_본문이_없다(String method, String path, int originalStatus, String injection)
            throws IOException {
        RawSocket.Response response =
                RawSocket.send(port, RawSocket.request(method, path).header(FAILURE_INJECTION_HEADER, injection));

        assertThat(response.status()).isEqualTo(originalStatus);
        assertThat(response.body()).as("본문 바이트").isEmpty();
    }

    @ParameterizedTest(name = "{0} {1} -> {2}, Accept {3}")
    @CsvSource({
        "TRACE, /api/v1/me/events, 405, a/b;q=x, 0",
        "TRACE, /api/v1/me/events, 405, invalid, 0",
        "GET, /test/nsu217/pre-authentication-failure, 500, a/b;q=x, 1",
        "GET, /test/nsu217/pre-authentication-failure, 500, invalid, 1"
    })
    void 해석할_수_없는_Accept로도_원래_상태이고_익명이_만드는_ERROR_WARN은_원래_예외_한_줄뿐이다(
            String method, String path, int originalStatus, String accept, int expectedLogCount) throws IOException {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response =
                    RawSocket.send(port, RawSocket.request(method, path).header("Accept", accept));

            assertThat(response.status()).isEqualTo(originalStatus);
            assertThat(errorAndWarnLoggers(capture, response.header("X-Request-Id")))
                    .as("이 요청의 ERROR·WARN 로그를 남긴 로거")
                    .hasSize(expectedLogCount)
                    .allMatch(logger -> logger.endsWith(REQUEST_ID_FILTER));
        }
    }

    @Test
    void 클라이언트_연결이_끊겨_오류_응답을_못_만들면_원래_상태로_고정하고_ERROR를_남기지_않는다() throws IOException {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response = RawSocket.send(
                    port,
                    RawSocket.request("TRACE", "/api/v1/me/events").header(FAILURE_INJECTION_HEADER, "client-abort"));

            assertThat(response.status()).isEqualTo(405);
            assertThat(response.body()).as("본문 바이트").isEmpty();
            assertThat(errorAndWarnLoggers(capture, response.header("X-Request-Id")))
                    .as("이 요청의 ERROR·WARN 로그를 남긴 로거")
                    .isEmpty();
        }
    }

    @ParameterizedTest(name = "{0} {1} 원래 {2}")
    @CsvSource({"TRACE, /api/v1/me/events, 405, false", "GET, /test/nsu217/pre-authentication-failure, 500, true"})
    void 오류_응답을_만들다_예외가_나도_최종_상태는_원래_상태이고_본문이_없으며_필터가_ERROR를_한_번_남긴다(
            String method, String path, int originalStatus, boolean originalExceptionLogged) throws IOException {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response =
                    RawSocket.send(port, RawSocket.request(method, path).header(FAILURE_INJECTION_HEADER, "throw"));

            assertThat(response.status()).isEqualTo(originalStatus);
            assertThat(response.body()).as("본문 바이트").isEmpty();
            List<String> expectedLoggers = originalExceptionLogged
                    ? List.of("ERROR " + REQUEST_ID_FILTER, "ERROR " + ERROR_DISPATCH_STATUS_FILTER)
                    : List.of("ERROR " + ERROR_DISPATCH_STATUS_FILTER);
            assertThat(errorAndWarnLoggers(capture, response.header("X-Request-Id")))
                    .as("이 요청의 ERROR·WARN 로그를 남긴 로거(최초 예외의 기록은 지우지 않는다)")
                    .containsExactlyInAnyOrderElementsOf(expectedLoggers);
        }
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({"TRACE, /api/v1/me/events, 405", "GET, /test/nsu217/pre-authentication-failure, 500"})
    void Accept의_C1_제어_문자로_오류_응답_만들기가_거절돼도_원래_상태이고_본문이_없다(String method, String path, int originalStatus)
            throws IOException {
        RawSocket.Response response =
                RawSocket.send(port, RawSocket.request(method, path).header("Accept", "application/json\u0085x"));

        assertThat(response.status()).isEqualTo(originalStatus);
        assertThat(response.body()).as("본문 바이트").isEmpty();
    }

    @Test
    void 토큰_없이_보호_경로는_AUTHENTICATION_REQUIRED_401이다() throws IOException {
        RawSocket.Response response = RawSocket.send(port, RawSocket.request("GET", "/api/v1/me/events"));

        assertThat(response.status()).isEqualTo(401);
        JsonNode body = JSON.readTree(response.bodyText());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("code", "message");
        assertThat(body.get("code").asString()).isEqualTo("AUTHENTICATION_REQUIRED");
    }

    @Test
    void 토큰_없이_없는_경로도_401이다() throws IOException {
        RawSocket.Response response = RawSocket.send(port, RawSocket.request("GET", "/api/v1/nope"));

        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void 토큰_없이_error를_직접_부르면_401이다() throws IOException {
        RawSocket.Response response = RawSocket.send(port, RawSocket.request("GET", "/error"));

        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void 인증_뒤_컨트롤러의_sendError는_실제_상태_418이다() throws IOException {
        RawSocket.Response response = RawSocket.send(
                port,
                RawSocket.request("GET", SEND_ERROR_AFTER_AUTHENTICATION).header("Authorization", bearer(partner)));

        assertThat(response.status()).isEqualTo(418);
    }

    @Test
    void 토큰_없이_보호_경로의_컨트롤러_sendError는_401이다() throws IOException {
        RawSocket.Response response = RawSocket.send(port, RawSocket.request("GET", SEND_ERROR_AFTER_AUTHENTICATION));

        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void 잘못된_토큰은_AUTHENTICATION_REQUIRED_401이다() throws IOException {
        RawSocket.Response response = RawSocket.send(
                port, RawSocket.request("GET", "/api/v1/me/events").header("Authorization", "Bearer not-a-token"));

        assertThat(response.status()).isEqualTo(401);
        JsonNode body = JSON.readTree(response.bodyText());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("code", "message");
    }

    /** ADR Decision 5: ERROR 디스패치를 익명에게 열어도 되는 전제. 하나라도 바뀌면 이 ADR로 다시 판단한다. */
    @Test
    void Tomcat_오류_페이지는_error_하나이고_처리기는_Boot_BasicErrorController다() {
        TomcatWebServer webServer =
                (TomcatWebServer) ((ServletWebServerApplicationContext) applicationContext).getWebServer();
        Context tomcatContext = (Context) webServer.getTomcat().getHost().findChildren()[0];

        assertThat(tomcatContext.findErrorPages())
                .as("Tomcat 컨텍스트에 등록된 오류 페이지")
                .singleElement()
                .satisfies(errorPage -> {
                    assertThat(errorPage.getLocation()).isEqualTo("/error");
                    assertThat(errorPage.getErrorCode()).as("상태별 페이지가 아니다").isZero();
                    assertThat(errorPage.getExceptionType()).as("예외별 페이지가 아니다").isNull();
                });
        assertThat(applicationContext.getBeansOfType(ErrorController.class).values())
                .as("ErrorController 빈")
                .singleElement()
                .isInstanceOf(BasicErrorController.class);
        // ErrorController가 아닌 컨트롤러도 메서드·헤더 조건으로 /error 일부를 가져갈 수 있어 MVC 매핑까지 본다
        List<HandlerMethod> errorHandlers =
                applicationContext.getBeansOfType(RequestMappingInfoHandlerMapping.class).values().stream()
                        .flatMap(mapping -> mapping.getHandlerMethods().entrySet().stream())
                        .filter(entry -> entry.getKey().getPathPatternsCondition().getPatterns().stream()
                                .anyMatch(pattern -> pattern.matches(PathContainer.parsePath("/error"))))
                        .map(Map.Entry::getValue)
                        .toList();
        assertThat(errorHandlers)
                .as("/error에 맞는 MVC 처리 메서드")
                .isNotEmpty()
                .allSatisfy(handler -> assertThat(handler.getBeanType()).isEqualTo(BasicErrorController.class));
    }

    /** 요청 ID가 같은 줄 가운데 WARN 이상인 줄의 "레벨 로거 이름". */
    private static List<String> errorAndWarnLoggers(LogCapture capture, String requestId) {
        return capture.lines().stream()
                .map(JSON::readTree)
                .filter(line -> requestId.equals(line.path("requestId").asString()))
                .filter(line ->
                        List.of("ERROR", "WARN").contains(line.path("level").asString()))
                .map(line -> line.get("level").asString() + " "
                        + line.get("logger_name").asString())
                .toList();
    }

    private static String completionPathAndStatus(String line) {
        Matcher matcher = COMPLETION_LINE.matcher(line);
        assertThat(matcher.find()).as("완료 줄 형식: " + line).isTrue();
        return matcher.group(1) + " -> " + matcher.group(2);
    }

    private RawSocket.Request withAuthorization(RawSocket.Request request, boolean withToken) {
        return withToken ? request.header("Authorization", bearer(partner)) : request;
    }

    /** 인증 뒤에 sendError(418)로 끝나는 테스트용 컨트롤러. */
    @RestController
    static class SendErrorController {

        @GetMapping(SEND_ERROR_AFTER_AUTHENTICATION)
        void sendError(HttpServletResponse response) throws IOException {
            response.sendError(418);
        }
    }

    /** 테스트용 필터 둘: Security 앞에서 예외를 던지는 필터(인증 전 필터의 예외 재현)와 ERROR 디스패치의 실패 주입 필터. */
    @TestConfiguration(proxyBeanMethods = false)
    static class PreAuthenticationProbeConfig {

        /** ErrorDispatchStatusFilter 뒤에서 오류 응답을 만들다 상태를 바꾸려는 시도를 흉내 낸다. */
        @Bean
        FilterRegistrationBean<Filter> errorResponseFailureInjectionFilter() {
            Filter filter = (request, response, chain) -> {
                String injection = ((HttpServletRequest) request).getHeader(FAILURE_INJECTION_HEADER);
                HttpServletResponse httpResponse = (HttpServletResponse) response;
                if ("send-error".equals(injection)) {
                    httpResponse.sendError(HttpServletResponse.SC_BAD_REQUEST);
                } else if ("set-status".equals(injection)) {
                    httpResponse.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                } else if ("reset".equals(injection)) {
                    httpResponse.reset();
                } else if ("redirect".equals(injection)) {
                    httpResponse.sendRedirect("/nsu217-redirect");
                } else if ("redirect-status".equals(injection)) {
                    httpResponse.sendRedirect("/nsu217-redirect", HttpServletResponse.SC_SEE_OTHER);
                } else if ("redirect-clear-buffer".equals(injection)) {
                    httpResponse.sendRedirect("/nsu217-redirect", false);
                } else if ("redirect-status-clear-buffer".equals(injection)) {
                    httpResponse.sendRedirect("/nsu217-redirect", HttpServletResponse.SC_SEE_OTHER, false);
                } else if ("client-abort".equals(injection)) {
                    throw new ClientAbortException(new IOException("연결이 끊겼다"));
                } else if ("throw".equals(injection)) {
                    throw new IllegalStateException("오류 응답 실패 " + FAILURE_MARKER);
                } else {
                    chain.doFilter(request, response);
                }
            };
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
            registration.setDispatcherTypes(DispatcherType.ERROR);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
            return registration;
        }

        @Bean
        FilterRegistrationBean<OncePerRequestFilter> preAuthenticationFailureFilter() {
            OncePerRequestFilter filter = new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(
                        HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                        throws ServletException, IOException {
                    throw new IllegalStateException("인증 전 필터 오류 " + FAILURE_MARKER);
                }
            };
            FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(filter);
            registration.addUrlPatterns(PRE_AUTHENTICATION_FAILURE);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
            return registration;
        }
    }
}
