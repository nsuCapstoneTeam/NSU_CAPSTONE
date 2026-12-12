package com.nsu.capstone.identity.security;

import com.nsu.capstone.global.exception.ConnectionWaitFailure;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * 탈퇴한 계정의 Access Token을 인증이 필요한 모든 요청에서 401로 거절한다(ADR authentication/02 D3). 재생 주소 발급처럼 기록을 쓰는 GET이 있어
 * 메서드를 가리지 않는다. 인증 바로 다음, 다른 검사보다 먼저 돈다. 공개 경로는 보지 않는다. 쓰기와 탈퇴의 겹침은 이 필터가 아니라 저장 트랜잭션의 계정
 * 잠금이 막는다.
 *
 * <p>빈으로 등록하지 않는다. 필터 빈은 서블릿 컨테이너에도 등록돼 인증 전에 한 번 더 돈다.
 */
@Slf4j
@RequiredArgsConstructor
public class WithdrawnAccountFilter extends OncePerRequestFilter {

    private final WithdrawnAccounts accounts;
    private final RequestMatcher publicEndpoints;
    private final AuthenticationEntryPoint entryPoint;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken) || publicEndpoints.matches(request)) {
            chain.doFilter(request, response);
            return;
        }
        boolean withdrawn;
        try {
            withdrawn = accounts.isWithdrawnOrMissing(authentication.getName(), request);
        } catch (DataAccessException e) {
            if (ConnectionWaitFailure.isCauseOf(e)) {
                // 처리기에 닿지 않으므로 ConnectionWaitFailureHandler와 같은 응답을 직접 쓴다(ADR db_timeouts/03 Decision 3)
                ConnectionWaitFailure.log(e);
                response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(ConnectionWaitFailure.RETRY_AFTER_SECONDS));
                write(response, ErrorCode.SERVER_BUSY);
                return;
            }
            // 401로 답하면 DB 장애에 화면이 로그아웃한다. 던지면 /error 디스패치가 Spring Boot 기본 오류 응답(500)을 만든다
            log.error("계정의 탈퇴 여부를 확인하지 못했습니다", e);
            write(response, ErrorCode.INTERNAL_SERVER_ERROR);
            return;
        }
        if (withdrawn) {
            SecurityContextHolder.clearContext();
            entryPoint.commence(request, response, new InvalidBearerTokenException("withdrawn account"));
            return;
        }
        chain.doFilter(request, response);
    }

    private void write(HttpServletResponse response, ErrorCode error) throws IOException {
        response.setStatus(error.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ErrorResponse.from(error));
    }
}
