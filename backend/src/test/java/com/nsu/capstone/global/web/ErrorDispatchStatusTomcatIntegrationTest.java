package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * ADR authentication/03: 인증 전에 거절된 요청도 ERROR 디스패치에서 원래 상태를 돌려받는다.
 * 방화벽·Tomcat·인증 전 필터의 거절은 실제 Tomcat에서만 ERROR 디스패치로 이어지므로 RANDOM_PORT로 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ErrorDispatchStatusTomcatIntegrationTest.PreAuthenticationProbeConfig.class)
class ErrorDispatchStatusTomcatIntegrationTest extends EventIntegrationTestBase {

    /** 인증 전 필터가 던지는 예외를 재현하는 경로(아래 테스트용 필터). */
    private static final String PRE_AUTHENTICATION_FAILURE = "/test/nsu217/pre-authentication-failure";

    @LocalServerPort
    int port;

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

    private RawSocket.Request withAuthorization(RawSocket.Request request, boolean withToken) {
        return withToken ? request.header("Authorization", bearer(partner)) : request;
    }

    /** Security 앞에서 예외를 던지는 테스트용 필터. 인증 전 필터의 예외를 재현한다. */
    @TestConfiguration(proxyBeanMethods = false)
    static class PreAuthenticationProbeConfig {

        @Bean
        FilterRegistrationBean<OncePerRequestFilter> preAuthenticationFailureFilter() {
            OncePerRequestFilter filter = new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(
                        HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                        throws ServletException, IOException {
                    throw new IllegalStateException("인증 전 필터 오류");
                }
            };
            FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(filter);
            registration.addUrlPatterns(PRE_AUTHENTICATION_FAILURE);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
            return registration;
        }
    }
}
