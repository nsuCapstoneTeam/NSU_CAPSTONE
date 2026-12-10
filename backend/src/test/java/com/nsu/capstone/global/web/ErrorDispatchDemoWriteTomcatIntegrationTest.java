package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * 시연 서버 쓰기 차단(00 §8)이 켜진 서버에서도 인증 전에 거절된 요청은 원래 상태를 돌려받는다(ADR authentication/03). ERROR 디스패치는 실제
 * Tomcat에서만 생긴다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {"nsu.test.demo-write.real-decision=true", "app.demo-write.allowed-emails="})
class ErrorDispatchDemoWriteTomcatIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Test
    void 허용_목록_밖_계정의_쓰기는_403_DEMO_WRITE_NOT_ALLOWED다() throws IOException {
        RawSocket.Response response = RawSocket.send(
                port, RawSocket.request("POST", "/api/v1/events").header("Authorization", bearer(partner)));

        assertThat(response.status()).isEqualTo(403);
        assertThat(JSON.readTree(response.bodyText()).path("code").asString()).isEqualTo("DEMO_WRITE_NOT_ALLOWED");
    }

    @Test
    void 허용_목록_밖_계정이_보낸_방화벽_거절_쓰기는_401도_403도_아닌_400이다() throws IOException {
        RawSocket.Response response = RawSocket.send(
                port, RawSocket.request("POST", "/api/v1/events;x").header("Authorization", bearer(partner)));

        assertThat(response.status()).isEqualTo(400);
        // 상태는 ErrorDispatchStatusFilter만으로도 400이다. ERROR 디스패치 허용이 빠지면 본문에 인증 코드가 실린다(ADR authentication/03 Decision 7)
        assertThat(response.bodyText()).doesNotContain("AUTHENTICATION_REQUIRED", "DEMO_WRITE_NOT_ALLOWED");
    }
}
