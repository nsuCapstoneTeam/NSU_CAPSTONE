package com.nsu.capstone.identity.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.OAuthLoginService;
import com.nsu.capstone.identity.domain.OAuthProvider;
import com.nsu.capstone.identity.oauth.OAuthBindingCookie;
import com.nsu.capstone.identity.oauth.OAuthResultStore;
import com.nsu.capstone.identity.oauth.OAuthUserIdentity;
import com.nsu.capstone.identity.oauth.OAuthUserIdentityNormalizerRegistry;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

class OAuthAuthenticationSuccessHandlerTest {

    private static final String DIGEST = "confirmed-digest";

    private final OAuthUserIdentityNormalizerRegistry normalizerRegistry =
            mock(OAuthUserIdentityNormalizerRegistry.class);
    private final OAuthLoginService loginService = mock(OAuthLoginService.class);
    private final OAuthResultStore resultStore = mock(OAuthResultStore.class);
    private final OAuthFrontendRedirectService redirectService = mock(OAuthFrontendRedirectService.class);
    private OAuthAuthenticationSuccessHandler handler;
    private OAuth2AuthenticationToken authentication;
    private OAuthUserIdentity identity;

    @BeforeEach
    void setUp() {
        handler = new OAuthAuthenticationSuccessHandler(normalizerRegistry, loginService, resultStore, redirectService);
        authentication = mock(OAuth2AuthenticationToken.class);
        OidcUser oidcUser = mock(OidcUser.class);
        identity = new OAuthUserIdentity(OAuthProvider.GOOGLE, "subject", null, false);
        when(authentication.getPrincipal()).thenReturn(oidcUser);
        when(authentication.getAuthorizedClientRegistrationId()).thenReturn("google");
        when(normalizerRegistry.normalize("google", oidcUser)).thenReturn(identity);
    }

    private MockHttpServletRequest confirmedRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        OAuthBindingCookie.confirm(request, DIGEST);
        return request;
    }

    @Test
    void passesConfirmedBindingDigestToTheResult() throws Exception {
        when(loginService.completeAuthentication(identity, DIGEST)).thenReturn("result-code");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(confirmedRequest(), response, authentication);

        verify(redirectService).redirect(response, "result-code");
    }

    @Test
    void redirectsToFallbackWithoutResultCodeWhenBindingWasNotConfirmed() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, authentication);

        verify(redirectService).redirectWithFallbackError(response);
        verify(redirectService, never()).redirect(any(), any());
        verifyNoInteractions(loginService, resultStore);
    }

    @Test
    void convertsExpectedDataAccessFailureToOneTimeErrorResult() throws Exception {
        when(loginService.completeAuthentication(identity, DIGEST))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        when(resultStore.saveError(ErrorCode.OAUTH_AUTHENTICATION_FAILED, DIGEST))
                .thenReturn("safe-result-code");
        MockHttpServletResponse response = new MockHttpServletResponse();

        try (CapturedLogs logs = CapturedLogs.of(OAuthAuthenticationSuccessHandler.class)) {
            handler.onAuthenticationSuccess(confirmedRequest(), response, authentication);

            // DB 장애는 문의 코드로 찾을 WARN 한 줄을 남긴다(NSU-160)
            assertEquals(
                    List.of("WARN OAuth 로그인 실패. 결과: OAUTH_AUTHENTICATION_FAILED, 경로: 결과 저장, 원인 타입: "
                            + "org.springframework.dao.DataAccessResourceFailureException"),
                    logs.linesStartingWith("OAuth 로그인 실패"));
        }
        verify(redirectService).redirect(response, "safe-result-code");
        verify(redirectService, never()).redirectWithFallbackError(response);
    }

    @Test
    void usesFixedFallbackRedirectWhenRedisCannotSaveErrorResult() throws Exception {
        when(loginService.completeAuthentication(identity, DIGEST))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        when(resultStore.saveError(ErrorCode.OAUTH_AUTHENTICATION_FAILED, DIGEST))
                .thenThrow(new DataAccessResourceFailureException("redis unavailable"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        try (CapturedLogs logs = CapturedLogs.of(OAuthAuthenticationSuccessHandler.class)) {
            handler.onAuthenticationSuccess(confirmedRequest(), response, authentication);

            // 결과 저장까지 실패해도 실패 리다이렉트 한 번에 줄은 하나다(계약: docs/api/artist-oauth-signup.md)
            assertEquals(
                    List.of("WARN OAuth 로그인 실패. 결과: OAUTH_AUTHENTICATION_FAILED, 경로: 저장소 장애, 원인 타입: "
                            + "org.springframework.dao.DataAccessResourceFailureException, 저장 실패 타입: "
                            + "org.springframework.dao.DataAccessResourceFailureException"),
                    logs.linesStartingWith("OAuth 로그인 실패"));
        }

        verify(redirectService).redirectWithFallbackError(response);
        verify(redirectService, never()).redirect(response, "database unavailable");
        verify(redirectService, never()).redirect(response, "redis unavailable");
    }

    @Test
    void preservesBusinessErrorResultHandling() throws Exception {
        when(loginService.completeAuthentication(identity, DIGEST))
                .thenThrow(new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS));
        when(resultStore.saveError(ErrorCode.EMAIL_ALREADY_EXISTS, DIGEST)).thenReturn("business-error-code");
        MockHttpServletResponse response = new MockHttpServletResponse();

        try (CapturedLogs logs = CapturedLogs.of(OAuthAuthenticationSuccessHandler.class)) {
            handler.onAuthenticationSuccess(confirmedRequest(), response, authentication);

            assertEquals(
                    List.of("INFO OAuth 로그인 실패. 결과: EMAIL_ALREADY_EXISTS, 경로: 결과 저장"),
                    logs.linesStartingWith("OAuth 로그인 실패"));
        }

        verify(redirectService).redirect(response, "business-error-code");
    }

    @Test
    void leavesOneLineWhenBusinessErrorResultCannotBeSaved() throws Exception {
        when(loginService.completeAuthentication(identity, DIGEST))
                .thenThrow(new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS));
        when(resultStore.saveError(ErrorCode.EMAIL_ALREADY_EXISTS, DIGEST))
                .thenThrow(new DataAccessResourceFailureException("redis unavailable"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        try (CapturedLogs logs = CapturedLogs.of(OAuthAuthenticationSuccessHandler.class)) {
            handler.onAuthenticationSuccess(confirmedRequest(), response, authentication);

            assertEquals(
                    List.of("WARN OAuth 로그인 실패. 결과: OAUTH_AUTHENTICATION_FAILED, 경로: 저장소 장애, 원인 타입: "
                            + "com.nsu.capstone.global.exception.BusinessException, 저장 실패 타입: "
                            + "org.springframework.dao.DataAccessResourceFailureException"),
                    logs.linesStartingWith("OAuth 로그인 실패"));
        }
        verify(redirectService).redirectWithFallbackError(response);
    }

    @Test
    void doesNotHideUnexpectedProgrammingErrors() {
        IllegalStateException programmingError = new IllegalStateException("unexpected bug");
        when(loginService.completeAuthentication(identity, DIGEST)).thenThrow(programmingError);

        assertThrows(
                IllegalStateException.class,
                () -> handler.onAuthenticationSuccess(
                        confirmedRequest(), new MockHttpServletResponse(), authentication));

        verify(resultStore, never()).saveError(ErrorCode.OAUTH_AUTHENTICATION_FAILED, DIGEST);
    }
}
