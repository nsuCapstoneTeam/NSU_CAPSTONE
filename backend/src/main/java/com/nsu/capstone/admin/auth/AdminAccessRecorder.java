package com.nsu.capstone.admin.auth;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.logging.RequestId;
import com.nsu.capstone.identity.application.ArtistReadAccess;
import com.nsu.capstone.identity.support.UuidV7Generator;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/** 관리자 핸들러를 부르기 전에 접속기록을 커밋한다(ADR admin_system/00 8번). 빈이 아니다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AdminAccessRecorder implements HandlerInterceptor {

    private final AdminAccessRecordRepository records;
    private final TransactionTemplate transaction;
    private final UuidV7Generator ids;
    private final Clock clock;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // Spring이 스스로 답하는 OPTIONS 처리기 등은 관리자 데이터를 읽지 않아 남기지 않는다
        if (!(handler instanceof HandlerMethod method) || !method.getBeanType().isAnnotationPresent(AdminApi.class)) {
            return true;
        }
        AdminOperator operator = operator();
        String route = request.getMethod() + " " + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        UUID subject = subject(request);
        UUID requestId = UUID.fromString(
                RequestId.current().orElseThrow(() -> new IllegalStateException("요청 ID가 없어 접속기록을 남길 수 없다")));
        // 기록하지 못하면 예외를 그대로 올려 핸들러를 부르지 않는다. 응답은 처리기가 정한다(연결 대기 실패는 503 SERVER_BUSY, 그 밖은 500)
        transaction.executeWithoutResult(
                status -> records.insert(ids.generate(), operator, requestId, route, subject, clock.instant()));
        return true;
    }

    private static AdminOperator operator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AdminOperator operator) {
            return operator;
        }
        throw new AccessDeniedException("관리자 운영자가 아니다");
    }

    private static UUID subject(HttpServletRequest request) {
        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        Object artistId = variables instanceof Map<?, ?> map ? map.get("artistId") : null;
        if (artistId == null) {
            return null;
        }
        try {
            // 응답이 INVALID_ARTIST_ID인 값은 대상 없이 남긴다. 검사는 컨트롤러와 같다
            return ArtistReadAccess.parseArtistId(artistId.toString());
        } catch (BusinessException invalid) {
            return null;
        }
    }
}
