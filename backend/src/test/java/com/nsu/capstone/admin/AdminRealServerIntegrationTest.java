package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;

/** 실제 Tomcat의 두 커넥터로 확인한다(ADR admin_system/00 4번). MockMvc는 커넥터와 `/error` 재전송이 없다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminRealServerIntegrationTest extends AdminIntegrationTestBase {

    private static final int REAL_ADMIN_PORT = TestSocketUtils.findAvailableTcpPort();

    private static final String SUMMARY = "/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60";

    @DynamicPropertySource
    static void adminPortProperty(DynamicPropertyRegistry registry) {
        registry.add("admin.server.port", () -> REAL_ADMIN_PORT);
    }

    @LocalServerPort
    private int publicPort;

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

    private HttpResponse<String> send(String method, int port, String path, String authorization)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
