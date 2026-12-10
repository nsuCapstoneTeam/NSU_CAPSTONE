package com.nsu.capstone.global.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.DisconnectedClientHelper;
import org.springframework.web.util.UrlPathHelper;

/**
 * 서블릿 오류 처리(ERROR 디스패치)의 최종 상태를 원래 상태로 지킨다(ADR authentication/03 Decision 7).
 * 오류 응답을 만들다 원래 요청 값을 다시 해석하며 실패하면 원래 상태가 다른 상태로 바뀌기 때문이다.
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@Component
class ErrorDispatchStatusFilter extends OncePerRequestFilter {

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getDispatcherType() != DispatcherType.ERROR;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        int originalStatus = originalStatusOf(request);
        if (!isAddressDecodable(request)) {
            response.setStatus(originalStatus);
            return;
        }
        PinnedStatusResponse pinned = new PinnedStatusResponse(response, originalStatus);
        boolean failed = false;
        try {
            filterChain.doFilter(request, pinned);
        } catch (IOException | ServletException | RuntimeException e) {
            if (response.isCommitted()) {
                throw e;
            }
            failed = true;
            if (!DisconnectedClientHelper.isClientDisconnectedException(e)) {
                // 연결이 끊긴 클라이언트는 ERROR로 남기지 않는다(RequestIdFilter와 같은 기준)
                log.error("오류 응답을 만들다 실패했다", e);
            }
        }
        if ((failed || pinned.isStatusAltered() || response.getStatus() != originalStatus) && !response.isCommitted()) {
            response.resetBuffer();
            response.setStatus(originalStatus);
        }
    }

    private static int originalStatusOf(HttpServletRequest request) {
        Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        return status instanceof Integer code ? code : HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
    }

    /** Spring MVC가 오류 본문을 쓸 때 쓰는 디코더로 원래 요청 주소를 디코딩해 본다. 디코딩할 수 없는 주소는 본문 없이 상태만 돌려준다. */
    private static boolean isAddressDecodable(HttpServletRequest request) {
        String address = UrlPathHelper.rawPathInstance.getOriginatingRequestUri(request);
        try {
            UrlPathHelper.defaultInstance.decodeRequestString(request, address);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 원래 상태와 다른 setStatus와 모든 sendError·sendRedirect를 원래 상태로 바꾸고, 그런 시도가 있었는지 기억한다. */
    private static final class PinnedStatusResponse extends HttpServletResponseWrapper {

        private final int originalStatus;

        @Getter
        private boolean statusAltered;

        PinnedStatusResponse(HttpServletResponse response, int originalStatus) {
            super(response);
            this.originalStatus = originalStatus;
        }

        @Override
        public void setStatus(int status) {
            statusAltered |= status != originalStatus;
            super.setStatus(originalStatus);
        }

        @Override
        public void sendError(int status) {
            statusAltered = true;
            super.setStatus(originalStatus);
        }

        @Override
        public void sendError(int status, String message) {
            statusAltered = true;
            super.setStatus(originalStatus);
        }

        @Override
        public void sendRedirect(String location) {
            statusAltered = true;
            super.setStatus(originalStatus);
        }

        @Override
        public void sendRedirect(String location, int status) {
            statusAltered = true;
            super.setStatus(originalStatus);
        }

        @Override
        public void sendRedirect(String location, boolean clearBuffer) {
            statusAltered = true;
            super.setStatus(originalStatus);
        }

        @Override
        public void sendRedirect(String location, int status, boolean clearBuffer) {
            statusAltered = true;
            super.setStatus(originalStatus);
        }
    }
}
