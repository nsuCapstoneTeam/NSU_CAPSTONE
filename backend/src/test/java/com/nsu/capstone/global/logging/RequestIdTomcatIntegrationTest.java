package com.nsu.capstone.global.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;

/**
 * 실제 Tomcat에서 확인한다. MockMvc의 응답은 커밋된 뒤에도 헤더를 받지만 Tomcat은 무시하므로,
 * 401/403처럼 Security 체인 안에서 커밋되는 응답의 헤더는 MockMvc로 증명되지 않는다(ADR logging/00 Decision 2).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RequestIdTomcatIntegrationTest extends EventIntegrationTestBase {

    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    // 서버가 응답하지 않을 때 CI job 제한(20분)까지 매달리지 않게 시간 제한을 둔다
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /**
     * 방화벽(StrictHttpFirewall)이 ;를 거절하면 Security의 기본 처리기(HttpStatusRequestRejectedHandler)가 sendError(400)으로 답하고,
     * Tomcat이 /error로 두 번째 디스패치를 연다. 예외는 필터 밖으로 나오지 않는다.
     * 한 요청의 ID는 하나여야 하고, Tomcat이 ID 없이 쓰던 Servlet.service() 줄이 생기지 않아야 한다.
     *
     * <p>응답 본문은 두 디스패치가 끝나기 전에 다 올 수 있다. 401 본문을 쓰는 진입점이 출력 스트림을 닫으면 Tomcat이 바로 보내기 때문이다(NSU-176).
     * 그래서 Connection: close로 보내고 서버가 연결을 닫을 때까지 읽는다. Tomcat은 두 디스패치와 그 안의 오류 로그를 모두 마친 뒤 연결을 닫는다.
     */
    @Test
    void 방화벽_거절의_두_디스패치는_같은_ID이고_ID_없는_Tomcat_오류_줄이_없다() throws Exception {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawHttp.Response response = RawHttp.send(
                    port,
                    RawHttp.bytes("GET /test/log-probe/a;b HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"));

            List<String> requestIds = headerValues(response, "X-Request-Id");
            assertThat(requestIds).as("응답 헤더 X-Request-Id").hasSize(1).allMatch(UUID_FORMAT.asMatchPredicate());
            String requestId = requestIds.get(0);

            List<String> lines = List.copyOf(capture.lines());
            // 앞 테스트 요청의 완료 줄도 응답 뒤에 남아 섞일 수 있어 응답 헤더 ID로 좁힌다. ERROR 디스패치가 새 ID를 만들면 이 줄은 1개뿐이다
            assertThat(lines.stream()
                            .filter(line ->
                                    line.contains("\"logger_name\":\"" + RequestIdFilter.class.getName() + "\""))
                            .filter(line -> line.contains("요청 처리 완료") && line.contains(requestId)))
                    .as("응답 헤더와 같은 ID의 REQUEST 디스패치와 ERROR 디스패치 완료 줄")
                    .hasSize(2);
            assertThat(lines).as("ID 없이 Tomcat이 쓰던 줄").noneMatch(line -> line.contains("Servlet.service()"));
        }
    }

    @Test
    void 토큰이_없는_401_응답에도_X_Request_Id가_실린다() throws Exception {
        HttpResponse<String> response = send("/api/v1/me/event-partner-profile", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1).allMatch(UUID_FORMAT.asMatchPredicate());
    }

    @Test
    void URL_규칙의_403_응답에도_X_Request_Id가_실린다() throws Exception {
        String artistToken = bearer(newUser(UserRole.ARTIST, "artist-tomcat-403@example.com"));

        HttpResponse<String> response = send("/api/v1/me/event-partner-profile", artistToken);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1).allMatch(UUID_FORMAT.asMatchPredicate());
    }

    /** 이름이 같은 응답 헤더의 값을 모두 돌려준다. RawHttp.Response.header()는 첫 값만 주므로 "정확히 한 개"를 셀 수 없다. */
    private static List<String> headerValues(RawHttp.Response response, String name) {
        String raw = response.raw();
        int headerEnd = raw.indexOf("\r\n\r\n");
        String prefix = name.toLowerCase(Locale.ROOT) + ":";
        return raw.substring(0, headerEnd < 0 ? raw.length() : headerEnd)
                .lines()
                .skip(1)
                .filter(line -> line.toLowerCase(Locale.ROOT).startsWith(prefix))
                .map(line -> line.substring(prefix.length()).strip())
                .toList();
    }

    private HttpResponse<String> send(String path, String authorization) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .GET();
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
