package com.nsu.capstone.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** 풀이 찬 서버에서 탈퇴 확인이 연결을 기다리다 실패하면 처리기와 같은 응답을 직접 쓴다(ADR db_timeouts/03 Decision 3, 시험 9). */
class WithdrawnAccountFilterConnectionWaitTest {

    private static final String USER_ID = "0192f3b0-7c1e-7a2b-9d4e-1a2b3c4d5e6f";

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final WithdrawnAccounts accounts = mock(WithdrawnAccounts.class);
    private final RequestMatcher nothingIsPublic = request -> false;
    private final AuthenticationEntryPoint entryPoint = mock(AuthenticationEntryPoint.class);
    private final WithdrawnAccountFilter filter =
            new WithdrawnAccountFilter(accounts, nothingIsPublic, entryPoint, objectMapper);
    private final FilterChain chain = mock(FilterChain.class);

    @BeforeEach
    void authenticate() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(USER_ID)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of(), USER_ID));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void answersTheSameServerBusyResponseAsTheHandlerWhenTheConnectionWaitFails() throws Exception {
        when(accounts.isWithdrawnOrMissing(any(String.class), any(HttpServletRequest.class)))
                .thenThrow(new CannotGetJdbcConnectionException(
                        "연결을 얻지 못했다", new SQLTransientConnectionException("대기 상한 초과")));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/me/events"), response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Retry-After")).isEqualTo("1");
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString())
                .isEqualTo(objectMapper.writeValueAsString(ErrorResponse.from(ErrorCode.SERVER_BUSY)));
    }

    @Test
    void logsThePoolExhaustionAsOneWarnLineThroughConnectionWaitFailure() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            when(accounts.isWithdrawnOrMissing(any(String.class), any(HttpServletRequest.class)))
                    .thenThrow(new CannotGetJdbcConnectionException(
                            "연결을 얻지 못했다", new SQLTransientConnectionException("대기 상한 초과")));

            filter.doFilter(
                    new MockHttpServletRequest("GET", "/api/v1/me/events"), new MockHttpServletResponse(), chain);
        } finally {
            root.detachAppender(appender);
        }

        assertThat(appender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(
                        Level.WARN,
                        "DB 연결 대기 상한을 넘겨 503으로 응답했다: "
                                + "CannotGetJdbcConnectionException > SQLTransientConnectionException"));
    }

    @Test
    void keepsTheOtherDatabaseFailuresAsInternalServerError() throws Exception {
        when(accounts.isWithdrawnOrMissing(any(String.class), any(HttpServletRequest.class)))
                .thenThrow(new DataAccessResourceFailureException("연결이 끊어졌다"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/me/events"), response, chain);

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getHeader("Retry-After")).isNull();
        assertThat(response.getContentAsString())
                .isEqualTo(objectMapper.writeValueAsString(ErrorResponse.from(ErrorCode.INTERNAL_SERVER_ERROR)));
    }
}
