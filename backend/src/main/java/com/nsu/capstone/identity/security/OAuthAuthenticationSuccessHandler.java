package com.nsu.capstone.identity.security;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.OAuthLoginService;
import com.nsu.capstone.identity.oauth.OAuthBindingCookie;
import com.nsu.capstone.identity.oauth.OAuthResultStore;
import com.nsu.capstone.identity.oauth.OAuthUserIdentity;
import com.nsu.capstone.identity.oauth.OAuthUserIdentityNormalizerRegistry;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

@Component
public class OAuthAuthenticationSuccessHandler implements AuthenticationSuccessHandler {

    private static final Logger log = LoggerFactory.getLogger(OAuthAuthenticationSuccessHandler.class);
    private static final String FALLBACK_RESULT = ErrorCode.OAUTH_AUTHENTICATION_FAILED.getCode();

    private final OAuthUserIdentityNormalizerRegistry normalizerRegistry;
    private final OAuthLoginService loginService;
    private final OAuthResultStore resultStore;
    private final OAuthFrontendRedirectService redirectService;

    public OAuthAuthenticationSuccessHandler(
            OAuthUserIdentityNormalizerRegistry normalizerRegistry,
            OAuthLoginService loginService,
            OAuthResultStore resultStore,
            OAuthFrontendRedirectService redirectService) {
        this.normalizerRegistry = normalizerRegistry;
        this.loginService = loginService;
        this.resultStore = resultStore;
        this.redirectService = redirectService;
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException, ServletException {
        // 저장소가 결합을 확인해야 인증까지 온다. 없으면 결과 코드를 만들지 않는다.
        Optional<String> confirmedDigest = OAuthBindingCookie.confirmedDigest(request);
        if (confirmedDigest.isEmpty()) {
            log.info("OAuth 로그인 실패. 결과: {}, 경로: 결합 미확인", FALLBACK_RESULT);
            redirectService.redirectWithFallbackError(response);
            return;
        }
        String bindingDigest = confirmedDigest.get();
        try {
            if (!(authentication instanceof OAuth2AuthenticationToken oauthToken)
                    || !(oauthToken.getPrincipal() instanceof OidcUser oidcUser)) {
                throw new BusinessException(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
            }
            OAuthUserIdentity identity =
                    normalizerRegistry.normalize(oauthToken.getAuthorizedClientRegistrationId(), oidcUser);
            redirectService.redirect(response, loginService.completeAuthentication(identity, bindingDigest));
        } catch (BusinessException exception) {
            redirectWithErrorResult(response, exception.getErrorCode(), bindingDigest, exception, false);
        } catch (DataAccessException exception) {
            redirectWithErrorResult(response, ErrorCode.OAUTH_AUTHENTICATION_FAILED, bindingDigest, exception, true);
        }
    }

    /**
     * 실패 결과를 저장해 보낸다. 실패 리다이렉트 한 번에 실패 줄을 하나만 남긴다. 결과 화면이 보여 주는 문의 코드(requestId)로 운영자가 이 줄을
     * 찾는다(NSU-160, docs/api/artist-oauth-signup.md). 저장에 실패하면 결과 코드 없이 보내고 그 경로로 남긴다.
     */
    private void redirectWithErrorResult(
            HttpServletResponse response,
            ErrorCode errorCode,
            String bindingDigest,
            RuntimeException failure,
            boolean serverFailure)
            throws IOException {
        String causeType = failure.getClass().getName();
        try {
            String resultCode = resultStore.saveError(errorCode, bindingDigest);
            if (serverFailure) {
                log.warn("OAuth 로그인 실패. 결과: {}, 경로: 결과 저장, 원인 타입: {}", errorCode.getCode(), causeType);
            } else {
                log.info("OAuth 로그인 실패. 결과: {}, 경로: 결과 저장", errorCode.getCode());
            }
            redirectService.redirect(response, resultCode);
        } catch (DataAccessException storeFailure) {
            log.warn(
                    "OAuth 로그인 실패. 결과: {}, 경로: 저장소 장애, 원인 타입: {}, 저장 실패 타입: {}",
                    FALLBACK_RESULT,
                    causeType,
                    storeFailure.getClass().getName());
            redirectService.redirectWithFallbackError(response);
        }
    }
}
