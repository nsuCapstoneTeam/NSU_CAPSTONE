package com.nsu.capstone.identity.security;

import com.nsu.capstone.global.logging.RequestId;
import com.nsu.capstone.identity.oauth.OAuthProperties;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * OAuth 결과 화면으로 보내는 리다이렉트를 만든다. 모든 리다이렉트에 이 요청의 ID를 {@code requestId}로 싣는다. 브라우저 화면 코드는
 * {@code 302}의 {@code X-Request-Id} 헤더를 읽지 못하므로, 로그인 실패 문의 코드로 쓸 값을 주소로 넘긴다(NSU-160,
 * docs/api/artist-oauth-signup.md).
 */
@Component
public class OAuthFrontendRedirectService {

    private static final String FALLBACK_ERROR = "OAUTH_AUTHENTICATION_FAILED";

    private final OAuthProperties properties;

    public OAuthFrontendRedirectService(OAuthProperties properties) {
        this.properties = properties;
    }

    public void redirect(HttpServletResponse response, String resultCode) throws IOException {
        send(response, frontend().queryParam("code", resultCode));
    }

    public void redirectWithLimitError(HttpServletResponse response, String error, Long retryAfter) throws IOException {
        var uri = frontend().queryParam("error", error);
        if (retryAfter != null) uri.queryParam("retryAfter", retryAfter);
        send(response, uri);
    }

    public void redirectWithFallbackError(HttpServletResponse response) throws IOException {
        send(response, frontend().queryParam("error", FALLBACK_ERROR));
    }

    private UriComponentsBuilder frontend() {
        return UriComponentsBuilder.fromUriString(properties.getFrontendRedirectUri());
    }

    /** 요청 스레드 밖이라 ID가 없으면 쿼리를 싣지 않는다. 프런트는 값이 없으면 문의 코드를 숨긴다. */
    private static void send(HttpServletResponse response, UriComponentsBuilder uri) throws IOException {
        RequestId.current().ifPresent(id -> uri.queryParam("requestId", id));
        response.sendRedirect(uri.build().encode().toUriString());
    }
}
