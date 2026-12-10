package com.nsu.capstone.global.web;

import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.ObjectMapper;

/**
 * 업로드 매핑의 multipart를 뺀 모든 요청의 본문을 64KiB로 제한한다(ADR request_body_limit/00, music_upload/04 §7.2). 순서는
 * 요청 ID 필터와 HTTP 관측 필터 다음이고, Spring Security보다 앞이다. Boot의 FormContentFilter는 꺼 두었다(ADR request_body_limit/01).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
// @WebMvcTest는 필터 빈만 올리고 일반 @Component는 빼므로, 필터가 필요한 빈을 직접 가져온다
@Import(MultipartEndpoints.class)
@RequiredArgsConstructor
class RequestBodyLimitFilter extends OncePerRequestFilter {

    static final int MAX_BODY_BYTES = 64 * 1024;

    private final ObjectMapper objectMapper;

    private final MultipartEndpoints multipartEndpoints;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean isMultipart = StringUtils.startsWithIgnoreCase(request.getContentType(), "multipart/");
        // 업로드 본문의 크기는 multipart 상한이 맡는다
        if (isMultipart && multipartEndpoints.accepts(request)) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            writeTooLarge(response);
            return;
        }
        // multipart를 켜면 Tomcat은 어느 경로든 getParameter*에서 본문을 파싱한다. 본문을 읽기 전에, 인증보다 먼저 거절한다
        if (isMultipart) {
            writeUnsupportedMultipart(request, response);
            return;
        }
        try {
            chain.doFilter(new BodyLimitedRequest(request, MAX_BODY_BYTES), response);
        } catch (IOException | ServletException | RuntimeException e) {
            if (!RequestBodyTooLargeException.isBodyTooLarge(e)) {
                throw e;
            }
            // 이미 나간 응답은 바꿀 수 없으므로 예외를 삼키고 끝낸다
            if (!response.isCommitted()) {
                // reset()은 앞 필터가 붙인 X-Request-Id 헤더까지 지운다
                response.resetBuffer();
                writeTooLarge(response);
            }
        }
    }

    /** Spring이 다른 경로의 415에 쓰는 ProblemDetail과 같은 모양이다 */
    private void writeUnsupportedMultipart(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "이 경로는 multipart 본문을 받지 않습니다.");
        try {
            problem.setInstance(URI.create(request.getRequestURI()));
        } catch (IllegalArgumentException e) {
            // 커넥터 설정에 따라 URI 문법에 어긋나는 글자가 경로에 남는다. 거절은 그대로 하고 instance만 뺀다
        }
        response.setStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private void writeTooLarge(HttpServletResponse response) throws IOException {
        ErrorCode errorCode = ErrorCode.REQUEST_BODY_TOO_LARGE;
        response.setStatus(errorCode.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ErrorResponse body = ErrorResponse.from(errorCode);
        ServletOutputStream out;
        try {
            out = response.getOutputStream();
        } catch (IllegalStateException writerInUse) {
            // 체인이 getWriter()를 이미 불렀다. resetBuffer()는 그 기록을 지우지 않아 getOutputStream()이 막힌다.
            // writer의 문자 인코딩은 이미 정해져 바꿀 수 없으므로, 어떤 인코딩에서도 깨지지 않게 ASCII로만 쓴다
            objectMapper.writer().with(JsonWriteFeature.ESCAPE_NON_ASCII).writeValue(response.getWriter(), body);
            return;
        }
        objectMapper.writeValue(out, body);
    }
}
