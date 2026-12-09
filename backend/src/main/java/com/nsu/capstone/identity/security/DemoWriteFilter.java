package com.nsu.capstone.identity.security;

import com.nsu.capstone.global.exception.ConnectionWaitFailure;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * 시연 서버의 공개 쓰기 차단(00 §8). 인증 바로 다음, 역할·본문 검사보다 먼저 돈다. 읽기가 아닌 요청은 허용 경로가 아니면 허용 계정만 통과한다. 토큰 없는
 * 요청은 여기서 판정하지 않고 인가가 401을 낸다.
 *
 * <p>빈으로 등록하지 않는다. 필터 빈은 서블릿 컨테이너에도 등록돼 인증 전에 한 번 더 돈다.
 */
@Slf4j
@RequiredArgsConstructor
public class DemoWriteFilter extends OncePerRequestFilter {

    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final DemoWriteAccess access;
    private final RequestMatcher openToEveryAccount;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (READ_METHODS.contains(request.getMethod())
                || !(authentication instanceof JwtAuthenticationToken)
                || openToEveryAccount.matches(request)) {
            chain.doFilter(request, response);
            return;
        }
        boolean allowed;
        try {
            allowed = access.allows(authentication.getName());
        } catch (DataAccessException e) {
            if (ConnectionWaitFailure.isCauseOf(e)) {
                // 처리기에 닿지 않으므로 ConnectionWaitFailureHandler와 같은 응답을 직접 쓴다(ADR db_timeouts/03 Decision 3)
                ConnectionWaitFailure.log(e);
                response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(ConnectionWaitFailure.RETRY_AFTER_SECONDS));
                write(response, ErrorCode.SERVER_BUSY);
                return;
            }
            // 던지면 /error 디스패치가 익명이라 401이 되어 화면이 다시 로그인을 안내한다
            log.error("시연 서버 쓰기 허용 계정을 확인하지 못했습니다", e);
            write(response, ErrorCode.INTERNAL_SERVER_ERROR);
            return;
        }
        if (!allowed) {
            write(response, ErrorCode.DEMO_WRITE_NOT_ALLOWED);
            return;
        }
        chain.doFilter(request, response);
    }

    private void write(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ErrorResponse.from(errorCode));
    }
}
