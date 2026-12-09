package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** ADR authentication/03 Verification 19: OAuth를 켠 실제 서버에서 익명 요청의 잘못된 퍼센트 인코딩 쿼리도 원래 상태를 받는다. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "auth.oauth.enabled=true",
            "auth.oauth.frontend-redirect-uri=https://frontend.test/oauth/result",
            "auth.oauth.google.enabled=true",
            "auth.oauth.google.client-id=google-client",
            "auth.oauth.google.client-secret=google-secret"
        })
class ErrorDispatchStatusOAuthTomcatIntegrationTest extends EventIntegrationTestBase {

    @LocalServerPort
    int port;

    @Test
    void 로그인_시작_주소의_잘못된_퍼센트_인코딩_쿼리는_Spring_Security가_정한_500이다() throws IOException {
        RawSocket.Response response =
                RawSocket.send(port, RawSocket.request("GET", "/api/v1/auth/oauth/authorization/google?action=%ZZ"));

        assertThat(response.status()).isEqualTo(500);
    }

    @ParameterizedTest(name = "토큰 있음={0}")
    @ValueSource(booleans = {false, true})
    void callback_주소의_잘못된_퍼센트_인코딩_쿼리는_토큰_유무와_상관없이_400이다(boolean withToken) throws IOException {
        RawSocket.Request request = RawSocket.request("GET", "/api/v1/auth/oauth/callback/google?code=%ZZ&state=x");
        RawSocket.Response response =
                RawSocket.send(port, withToken ? request.header("Authorization", bearer(partner)) : request);

        assertThat(response.status()).isEqualTo(400);
    }
}
