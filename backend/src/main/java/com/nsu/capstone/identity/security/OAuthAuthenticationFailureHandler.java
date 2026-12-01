package com.nsu.capstone.identity.security;

import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.oauth.OAuthBindingCookie;
import com.nsu.capstone.identity.oauth.OAuthResultStore;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

@Component
public class OAuthAuthenticationFailureHandler implements AuthenticationFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(OAuthAuthenticationFailureHandler.class);
    private static final String FALLBACK_RESULT = ErrorCode.OAUTH_AUTHENTICATION_FAILED.getCode();

    private final OAuthResultStore resultStore;
    private final OAuthFrontendRedirectService redirectService;

    public OAuthAuthenticationFailureHandler(
            OAuthResultStore resultStore, OAuthFrontendRedirectService redirectService) {
        this.resultStore = resultStore;
        this.redirectService = redirectService;
    }

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException, ServletException {
        // 결합이 확인되지 않은 흐름(인가 요청 없음, nonce 불일치, 쿠키 없음, 위조 콜백)에는
        // 결과 코드를 만들지 않는다. ADR authentication/01 Decision 3.
        // 실패마다 한 줄을 남긴다. 결과 화면이 보여 주는 문의 코드(requestId)로 운영자가 이 줄을 찾는다(NSU-160).
        // Spring의 OAuth2Error 설명·코드는 Provider 응답에서 올 수 있어 남기지 않고 예외 클래스 이름만 남긴다.
        String causeType = exception.getClass().getName();
        Optional<String> bindingDigest = OAuthBindingCookie.confirmedDigest(request);
        if (bindingDigest.isEmpty()) {
            log.info("OAuth 로그인 실패. 결과: {}, 경로: 결합 미확인, 원인 타입: {}", FALLBACK_RESULT, causeType);
            redirectService.redirectWithFallbackError(response);
            return;
        }
        ErrorCode errorCode = hasCause(exception, RestClientException.class)
                ? ErrorCode.OAUTH_PROVIDER_UNAVAILABLE
                : ErrorCode.OAUTH_AUTHENTICATION_FAILED;
        try {
            String resultCode = resultStore.saveError(errorCode, bindingDigest.get());
            if (errorCode == ErrorCode.OAUTH_PROVIDER_UNAVAILABLE) {
                log.warn("OAuth 로그인 실패. 결과: {}, 경로: 결과 저장, 원인 타입: {}", errorCode.getCode(), causeType);
            } else {
                log.info("OAuth 로그인 실패. 결과: {}, 경로: 결과 저장, 원인 타입: {}", errorCode.getCode(), causeType);
            }
            redirectService.redirect(response, resultCode);
        } catch (DataAccessException dataAccessException) {
            log.warn(
                    "OAuth 로그인 실패. 결과: {}, 경로: 저장소 장애, 원인 타입: {}, 저장 실패 타입: {}",
                    FALLBACK_RESULT,
                    causeType,
                    dataAccessException.getClass().getName());
            redirectService.redirectWithFallbackError(response);
        }
    }

    private boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        Throwable current = throwable;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
