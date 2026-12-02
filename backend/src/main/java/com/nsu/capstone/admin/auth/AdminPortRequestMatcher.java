package com.nsu.capstone.admin.auth;

import jakarta.servlet.http.HttpServletRequest;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 요청이 들어온 소켓의 포트로 고른다. 헤더(`X-Forwarded-Port` 등)는 보지 않는다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class AdminPortRequestMatcher implements RequestMatcher {

    private final AdminServerProperties server;

    @Override
    public boolean matches(HttpServletRequest request) {
        try {
            return server.isAdminPort(request.getLocalPort());
        } catch (UnsupportedOperationException e) {
            // WebInvocationPrivilegeEvaluator의 가짜 요청(소켓 없음)은 관리자 포트가 아니다. 실제 요청은 언제나 소켓이 있다
            return false;
        }
    }
}
