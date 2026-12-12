package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.sql.DataSource;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 Tomcat의 두 커넥터로 확인한다(ADR admin_system/00 4번). MockMvc는 커넥터와 `/error` 재전송이 없다. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // 배포 설정(NSU-129)이다. 전달 헤더를 해석하는 필터가 보안 체인 앞에 선다
        properties = "server.forward-headers-strategy=framework")
class AdminRealServerIntegrationTest extends AdminIntegrationTestBase {

    private static final int REAL_ADMIN_PORT = TestSocketUtils.findAvailableTcpPort();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Duration COMPLETION_LINE_TIMEOUT = Duration.ofSeconds(10);

    private static final String COMPLETION_MESSAGE = "요청 처리 완료";

    private static final String AUTHENTICATION_FAILURE_MESSAGE = "관리자 API 인증에 실패했다";

    private static final String SUMMARY = "/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60";

    @DynamicPropertySource
    static void adminPortProperty(DynamicPropertyRegistry registry) {
        registry.add("admin.server.port", () -> REAL_ADMIN_PORT);
    }

    @LocalServerPort
    private int publicPort;

    @Autowired
    private ServletWebServerApplicationContext serverContext;

    @Autowired
    private Environment environment;

    @Autowired
    private DataSource dataSource;

    // 서버가 응답하지 않을 때 CI job 제한까지 매달리지 않게 시간 제한을 둔다
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void 관리자_포트는_따로_열리고_공개_포트의_관리자_경로는_404다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        HttpResponse<String> onAdminPort = send("GET", REAL_ADMIN_PORT, SUMMARY, null);
        HttpResponse<String> onPublicPort = send("GET", publicPort, SUMMARY, key.bearer());

        assertThat(onAdminPort.statusCode()).isEqualTo(401);
        assertThat(onAdminPort.body()).contains("AUTHENTICATION_REQUIRED");
        assertThat(onPublicPort.statusCode()).isEqualTo(404);
        assertThat(onPublicPort.body()).isEmpty();
    }

    @Test
    void 공개_포트에서_전달_헤더로_관리자_포트를_흉내_내도_404다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        HttpResponse<String> response = send(
                "GET",
                publicPort,
                SUMMARY,
                key.bearer(),
                "X-Forwarded-Port",
                String.valueOf(REAL_ADMIN_PORT),
                "X-Forwarded-Host",
                "127.0.0.1:" + REAL_ADMIN_PORT,
                "Forwarded",
                "host=127.0.0.1:" + REAL_ADMIN_PORT);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEmpty();
    }

    /** `ForwardedHeaderFilter`는 `Forwarded: by=`로 `getLocalPort()`를 바꾼다. 체인은 소켓의 포트로 고른다(계약 12 §1.1). */
    @Test
    void 공개_포트에서_Forwarded_by로_관리자_포트를_흉내_내도_404이고_기록이_없다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        HttpResponse<String> response =
                send("GET", publicPort, SUMMARY, key.bearer(), "Forwarded", "by=\"_x:" + REAL_ADMIN_PORT + "\"");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEmpty();
        assertThat(accessRecordCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "*/*"})
    void 키_없는_401은_Accept와_상관없이_JSON_본문이다(String accept) throws Exception {
        HttpResponse<String> response = send("GET", REAL_ADMIN_PORT, SUMMARY, null, "Accept", accept);

        assertJsonError(response, 401, "AUTHENTICATION_REQUIRED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "*/*"})
    void 없는_아티스트의_404는_Accept와_상관없이_JSON_본문이다(String accept) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        HttpResponse<String> response = send("GET", REAL_ADMIN_PORT, SUMMARY, key.bearer(), "Accept", accept);

        assertJsonError(response, 404, "ARTIST_NOT_FOUND");
    }

    /** 인증 중 DB 오류도 관리자 오류 본문을 쓴다(계약 12 §1.4). 보안 필터의 예외는 `@RestControllerAdvice`에 닿지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"text/html", "*/*"})
    void 키를_조회하지_못하면_Accept와_상관없이_500_INTERNAL_SERVER_ERROR_본문이다(String accept) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");
        jdbcTemplate.execute("ALTER TABLE admin_api_keys RENAME TO admin_api_keys_hidden");
        HttpResponse<String> response;
        try {
            response = send("GET", REAL_ADMIN_PORT, SUMMARY, key.bearer(), "Accept", accept);
        } finally {
            jdbcTemplate.execute("ALTER TABLE admin_api_keys_hidden RENAME TO admin_api_keys");
        }

        assertJsonError(response, 500, "INTERNAL_SERVER_ERROR");
    }

    /** 키 조회가 연결을 얻지 못하면 처리기와 같은 503이다. 보안 필터의 실패라 `HandlerExceptionResolver`로 넘긴다(계약 12 §6, ADR db_timeouts/03 결정 3). */
    @Test
    void 풀을_모두_빌린_채_등록된_키로_부르면_503_SERVER_BUSY이고_연결이_돌아오면_200이다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        String path = "/api/admin/v1/artists/" + artist.getId();

        TimedResponse busy = whilePoolIsExhausted(key.bearer(), path);

        busy.assertServerBusy();
        assertThat(send("GET", REAL_ADMIN_PORT, path, key.bearer()).statusCode())
                .isEqualTo(200);
    }

    /** 키 조회 전에 연결을 기다리다 실패하므로 키가 등록됐는지 응답으로 드러나지 않는다(계약 12 §6). */
    @Test
    void 풀을_모두_빌린_채_모르는_키로_불러도_등록된_키와_같은_503이다() throws Exception {
        AdminTestKey known = issueKeyTo("octocat");
        AdminTestKey unknown = AdminTestKey.generate();

        TimedResponse knownBusy = whilePoolIsExhausted(known.bearer(), SUMMARY);
        TimedResponse unknownBusy = whilePoolIsExhausted(unknown.bearer(), SUMMARY);

        unknownBusy.assertServerBusy();
        assertThat(unknownBusy.observable()).isEqualTo(knownBusy.observable());
    }

    /** 형식 밖 값은 DB를 보지 않으므로 풀이 차 있어도 401이다(계약 12 §6). */
    @Test
    void 풀을_모두_빌린_채_형식_밖_값으로_부르면_401_AUTHENTICATION_REQUIRED다() throws Exception {
        HttpResponse<String> response =
                whilePoolIsExhausted("Bearer not-an-admin-key", SUMMARY).response();

        assertJsonError(response, 401, "AUTHENTICATION_REQUIRED");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    }

    private TimedResponse whilePoolIsExhausted(String authorization, String path) throws Exception {
        int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        List<Connection> held = new ArrayList<>();
        try {
            for (int i = 0; i < size; i++) {
                held.add(dataSource.getConnection());
            }
            long startedAt = System.nanoTime();
            HttpResponse<String> response = send("GET", REAL_ADMIN_PORT, path, authorization);
            return new TimedResponse(response, Duration.ofNanos(System.nanoTime() - startedAt));
        } finally {
            for (Connection connection : held) {
                connection.close();
            }
        }
    }

    private record TimedResponse(HttpResponse<String> response, Duration elapsed) {

        void assertServerBusy() {
            assertJsonError(response, 503, "SERVER_BUSY");
            assertThat(response.headers().firstValue("Retry-After")).hasValue("1");
            assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
            assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
        }

        /** 오류 본문은 code와 message뿐이라 요청마다 다른 필드가 없다. */
        List<Object> observable() {
            return List.of(
                    response.statusCode(),
                    response.headers().allValues("Retry-After"),
                    response.headers().allValues("Content-Type"),
                    response.body());
        }
    }

    @Test
    void 성공_응답도_Accept가_text_html이어도_200_JSON이다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        HttpResponse<String> response = send(
                "GET", REAL_ADMIN_PORT, "/api/admin/v1/artists/" + artist.getId(), key.bearer(), "Accept", "text/html");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/json"));
        assertThat(response.body()).contains("\"accountStatus\":\"ACTIVE\"");
    }

    /** 잘못 인코딩된 폼 본문은 인증 전에 읽지 않으므로(`FormContentFilter`를 끈다, ADR request_body_limit/01) 어느 메서드도 500이 아니다(계약 12 §6). */
    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void 잘못_인코딩된_폼_본문은_키가_없으면_401이고_관리자_키면_405다(String method) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        LoggedResponse withoutKey = sendFormLogged(method, null, "a=%zz");
        LoggedResponse withKey = sendFormLogged(method, key.bearer(), "a=%zz");

        assertThat(withoutKey.status()).isEqualTo(401);
        assertThat(withKey.status()).isEqualTo(405);
        // ADR request_body_limit/01 테스트 기준 8. 실패 메시지에는 줄의 내용이 아니라 로거 이름만 싣는다
        assertThat(withoutKey.loggers("WARN", AUTHENTICATION_FAILURE_MESSAGE))
                .as("키 없는 요청의 인증 실패 WARN 줄의 로거")
                .hasSize(1);
        assertThat(withoutKey.loggers("ERROR", null)).as("키 없는 요청의 ERROR 줄의 로거").isEmpty();
        assertThat(withKey.loggers("ERROR", null)).as("관리자 키 요청의 ERROR 줄의 로거").isEmpty();
    }

    /** 요청 하나를 보내고 그 동안 남은 로그를 함께 돌려준다. 완료 줄은 응답을 보낸 뒤 남으므로 줄이 모일 때까지 기다린 뒤 센다. */
    private LoggedResponse sendFormLogged(String method, String authorization, String body) throws Exception {
        try (LogCapture capture = LogCapture.start(environment)) {
            int status = sendForm(method, authorization, body).statusCode();
            awaitCompletionLine(capture);
            return new LoggedResponse(
                    status, capture.lines().stream().map(JSON::readTree).toList());
        }
    }

    private static void awaitCompletionLine(LogCapture capture) throws InterruptedException {
        Instant deadline = Instant.now().plus(COMPLETION_LINE_TIMEOUT);
        while (capture.lines().stream().noneMatch(line -> line.contains(COMPLETION_MESSAGE))) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("요청 처리 완료 줄이 모이지 않았다");
            }
            Thread.sleep(20);
        }
    }

    private record LoggedResponse(int status, List<JsonNode> events) {

        /** level 줄 중 message를 포함하는(null이면 모두) 줄의 로거 이름. */
        List<String> loggers(String level, String message) {
            return events.stream()
                    .filter(event -> level.equals(event.path("level").asString("")))
                    .filter(event -> message == null
                            || event.path("message").asString("").contains(message))
                    .map(event -> event.path("logger_name").asString("(로거 이름 없음)"))
                    .toList();
        }
    }

    private HttpResponse<String> sendForm(String method, String authorization, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + REAL_ADMIN_PORT + SUMMARY))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertJsonError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/json"));
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }

    /** Boot는 폼 파싱 상한을 주 커넥터에만 건다. 관리자 커넥터도 00 §12의 상한을 쓴다. */
    @Test
    void 두_커넥터의_폼_본문_상한은_64KiB다() {
        Connector[] connectors = ((TomcatWebServer) serverContext.getWebServer())
                .getTomcat()
                .getService()
                .findConnectors();

        assertThat(connectors)
                .hasSize(2)
                .allSatisfy(connector -> assertThat(connector.getMaxPostSize()).isEqualTo(64 * 1024));
    }

    /** 설정한 주소가 커넥터에 걸린다. 걸리지 않으면 모든 인터페이스에 열린다(계약 12 §1.1). */
    @Test
    void 관리자_커넥터는_기본_주소_127_0_0_1에_붙는다() throws Exception {
        Connector admin = Arrays.stream(((TomcatWebServer) serverContext.getWebServer())
                        .getTomcat()
                        .getService()
                        .findConnectors())
                .filter(connector -> connector.getPort() == REAL_ADMIN_PORT)
                .findFirst()
                .orElseThrow();

        assertThat(((AbstractProtocol<?>) admin.getProtocolHandler()).getAddress())
                .isEqualTo(InetAddress.getByName("127.0.0.1"));
    }

    /** 컨테이너 수준 오류가 `/error` 재전송에서 401·403으로 바뀌지 않는다(계약 12 §1.4). */
    @Test
    void 유효한_키로_모르는_관리자_경로를_부르면_404다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        HttpResponse<String> response = send("GET", REAL_ADMIN_PORT, "/api/admin/v1/unknown", key.bearer());

        assertThat(response.statusCode()).isEqualTo(404);
    }

    /** Tomcat과 방화벽이 보안 검사 전에 거절하는 요청은 `sendError`를 타고 `/error`로 다시 온다. 계약 밖이고 접속기록을 남기지 않는다(계약 12 §1.4). */
    @ParameterizedTest
    @CsvSource({"TRACE, /api/admin/v1/unknown, 405", "GET, /api/admin/v1/unknown;x=1, 400"})
    void 컨테이너가_거절한_관리자_포트_요청은_키와_상관없이_같은_상태이고_기록이_없다(String method, String path, int expected) throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        assertThat(send(method, REAL_ADMIN_PORT, path, null).statusCode()).isEqualTo(expected);
        assertThat(send(method, REAL_ADMIN_PORT, path, key.bearer()).statusCode())
                .isEqualTo(expected);
        assertThat(accessRecordCount()).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "TRACE, /api/admin/v1/unknown, /api/v1/unknown, 405",
        "GET, /api/admin/v1/unknown;x=1, /api/v1/unknown;x=1, 400"
    })
    void 공개_포트의_컨테이너_거절_응답은_관리자가_아닌_같은_요청과_같고_원래_상태다(String method, String adminPath, String otherPath, int expected)
            throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        for (String authorization : new String[] {null, key.bearer()}) {
            HttpResponse<String> admin = send(method, publicPort, adminPath, authorization);
            HttpResponse<String> other = send(method, publicPort, otherPath, authorization);

            assertThat(admin.statusCode()).isEqualTo(expected);
            assertThat(other.statusCode()).isEqualTo(expected);
            assertThat(withoutRequestDetails(admin.body())).isEqualTo(withoutRequestDetails(other.body()));
        }
        assertThat(accessRecordCount()).isZero();
    }

    /** Boot 기본 오류 본문의 시각과 경로는 요청마다 다르다. */
    private static String withoutRequestDetails(String body) {
        return body.replaceAll("\"(timestamp|path)\":\"[^\"]*\"", "");
    }

    private Integer accessRecordCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM admin_access_records", Integer.class);
    }

    private HttpResponse<String> send(String method, int port, String path, String authorization, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (headers.length > 0) {
            request.headers(headers);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
