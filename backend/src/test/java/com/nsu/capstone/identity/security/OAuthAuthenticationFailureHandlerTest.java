package com.nsu.capstone.identity.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.oauth.OAuthBindingCookie;
import com.nsu.capstone.identity.oauth.OAuthResultStore;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.client.RestClientException;

class OAuthAuthenticationFailureHandlerTest {

    private final OAuthResultStore resultStore = mock(OAuthResultStore.class);
    private final OAuthFrontendRedirectService redirectService = mock(OAuthFrontendRedirectService.class);
    private OAuthAuthenticationFailureHandler handler;

    @BeforeEach
    void setUp() {
        handler = new OAuthAuthenticationFailureHandler(resultStore, redirectService);
    }

    @Test
    void preservesProviderFailureOneTimeResultRedirect() throws Exception {
        AuthenticationException failure = new AuthenticationServiceException(
                "provider authentication failed", new RestClientException("provider unavailable"));
        when(resultStore.saveError(ErrorCode.OAUTH_PROVIDER_UNAVAILABLE, "confirmed-digest"))
                .thenReturn("safe-result-code");
        MockHttpServletResponse response = new MockHttpServletResponse();

        try (CapturedLogs logs = CapturedLogs.of(OAuthAuthenticationFailureHandler.class)) {
            handler.onAuthenticationFailure(confirmedRequest(), response, failure);

            // Provider 장애는 문의 코드로 찾을 WARN 한 줄을 남긴다(NSU-160)
            assertEquals(
                    List.of("WARN OAuth 로그인 실패. 결과: OAUTH_PROVIDER_UNAVAILABLE, 경로: 결과 저장, 원인 타입: "
                            + "org.springframework.security.authentication.AuthenticationServiceException"),
                    logs.linesStartingWith("OAuth 로그인 실패"));
        }
        verify(redirectService).redirect(response, "safe-result-code");
        verify(redirectService, never()).redirectWithFallbackError(response);
    }

    @Test
    void redirectsToFallbackWithoutResultCodeWhenBindingWasNotConfirmed() throws Exception {
        AuthenticationException failure = new AuthenticationServiceException("authorization_request_not_found");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationFailure(new MockHttpServletRequest(), response, failure);

        verify(redirectService).redirectWithFallbackError(response);
        verify(redirectService, never()).redirect(any(), any());
        verifyNoInteractions(resultStore);
    }

    private MockHttpServletRequest confirmedRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        OAuthBindingCookie.confirm(request, "confirmed-digest");
        return request;
    }

    @Test
    void usesFixedFallbackRedirectWhenRedisCannotSaveFailureResult() throws Exception {
        AuthenticationException failure = new AuthenticationServiceException("authentication failed");
        when(resultStore.saveError(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "confirmed-digest"))
                .thenThrow(new DataAccessResourceFailureException("redis unavailable"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        try (CapturedLogs logs = CapturedLogs.of(OAuthAuthenticationFailureHandler.class)) {
            handler.onAuthenticationFailure(confirmedRequest(), response, failure);

            assertEquals(
                    List.of("WARN OAuth 로그인 실패. 결과: OAUTH_AUTHENTICATION_FAILED, 경로: 저장소 장애, 원인 타입: "
                            + "org.springframework.security.authentication.AuthenticationServiceException, 저장 실패 타입: "
                            + "org.springframework.dao.DataAccessResourceFailureException"),
                    logs.linesStartingWith("OAuth 로그인 실패"));
        }
        verify(redirectService).redirectWithFallbackError(response);
        verify(redirectService, never()).redirect(response, "authentication failed");
        verify(redirectService, never()).redirect(response, "redis unavailable");
    }

    @Test
    void doesNotHideUnexpectedProgrammingErrors() throws Exception {
        AuthenticationException failure = new AuthenticationServiceException("authentication failed");
        when(resultStore.saveError(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "confirmed-digest"))
                .thenThrow(new IllegalStateException("unexpected bug"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(
                IllegalStateException.class,
                () -> handler.onAuthenticationFailure(confirmedRequest(), response, failure));

        verify(redirectService, never()).redirectWithFallbackError(response);
    }
}
