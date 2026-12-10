package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.ServletRequest;
import java.io.PrintWriter;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("요청 본문 상한 필터")
class RequestBodyLimitFilterTest {

    private static final int LIMIT = RequestBodyLimitFilter.MAX_BODY_BYTES;

    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final MultipartEndpoints endpoints = endpoints(UploadController.class);
    private final RequestBodyLimitFilter filter = new RequestBodyLimitFilter(objectMapper, endpoints);

    @Test
    void 업로드_매핑이_아닌_경로의_multipart는_본문과_체인을_열지_않고_415_ProblemDetail이다() throws Exception {
        MockHttpServletRequest request = multipart("POST", "/api/v1/events");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> chainCalled.set(true));

        assertThat(chainCalled).as("체인을 불렀는가").isFalse();
        assertThat(response.getStatus()).isEqualTo(415);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(body.get("status").asInt()).isEqualTo(415);
        assertThat(body.get("title").asString()).isEqualTo("Unsupported Media Type");
        assertThat(body.get("detail").asString()).isEqualTo("이 경로는 multipart 본문을 받지 않습니다.");
        assertThat(body.get("instance").asString()).isEqualTo("/api/v1/events");
    }

    /** 커넥터 설정에 따라 URI 문법에 어긋나는 글자가 경로에 남아 들어온다. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/test/no tes", "/api/v1/test/notes|x"})
    void 경로를_URI로_만들_수_없는_multipart도_instance_없이_415다(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(multipart("POST", path), response, (req, res) -> {
            throw new AssertionError("체인을 부르면 안 된다");
        });

        assertThat(response.getStatus()).isEqualTo(415);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(body.get("status").asInt()).isEqualTo(415);
        assertThat(body.hasNonNull("instance")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"POST, /api/v1/test/songs", "PUT, /api/v1/test/songs/42/certificate"})
    void 업로드_매핑의_multipart는_상한보다_커도_감싸지_않고_체인에_넘긴다(String method, String path) throws Exception {
        MockHttpServletRequest request = multipart(method, path);
        request.setContent(new byte[LIMIT + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<ServletRequest> passed = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> passed.set(req));

        assertThat(passed.get()).isSameAs(request);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({
        "GET, /api/v1/test/songs",
        "POST, /api/v1/test/songs/42/certificate",
        "POST, /api/v1/test/notes",
        "POST, /api/v1/test/songs/"
    })
    void 업로드_매핑과_메서드나_경로가_다른_multipart는_415다(String method, String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(multipart(method, path), response, (req, res) -> {
            throw new AssertionError("체인을 부르면 안 된다");
        });

        assertThat(response.getStatus()).isEqualTo(415);
    }

    private static MockHttpServletRequest multipart(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path) {
            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("본문을 열면 안 된다");
            }
        };
        request.setContentType("Multipart/Form-Data; boundary=x");
        return request;
    }

    private static MultipartEndpoints endpoints(Class<?> controller) {
        StaticApplicationContext context = new StaticApplicationContext();
        context.registerSingleton(controller.getSimpleName(), controller);
        context.refresh();
        RequestMappingHandlerMapping mapping = new RequestMappingHandlerMapping();
        mapping.setApplicationContext(context);
        mapping.afterPropertiesSet();
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("requestMappingHandlerMapping", mapping);
        MultipartEndpoints endpoints =
                new MultipartEndpoints(factory.getBeanProvider(RequestMappingHandlerMapping.class));
        endpoints.afterSingletonsInstantiated();
        return endpoints;
    }

    @RestController
    static class UploadController {

        @MultipartEndpoint
        @PostMapping("/api/v1/test/songs")
        void upload() {}

        @MultipartEndpoint
        @PutMapping("/api/v1/test/songs/{songId}/certificate")
        void certificate() {}

        @PostMapping("/api/v1/test/notes")
        void note() {}
    }

    @Test
    void Content_Length가_상한보다_크면_체인과_본문을_열지_않고_413이다() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest() {
            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("본문을 열면 안 된다");
            }
        };
        request.setContent(new byte[LIMIT + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> chainCalled.set(true));

        assertThat(chainCalled).as("체인을 불렀는가").isFalse();
        assertTooLarge(response);
    }

    @Test
    void Content_Length가_없어도_체인이_상한보다_많이_읽으면_413이다() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(
                chunked(new byte[LIMIT + 1]),
                response,
                (req, res) -> req.getInputStream().readAllBytes());

        assertTooLarge(response);
    }

    @Test
    void 체인이_정확히_상한만큼_읽는_것은_통과한다() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicInteger bytesRead = new AtomicInteger();

        filter.doFilter(
                chunked(new byte[LIMIT]),
                response,
                (req, res) -> bytesRead.set(req.getInputStream().readAllBytes().length));

        assertThat(bytesRead).hasValue(LIMIT);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void 체인_안에서_초과_예외가_나면_413을_쓰고_앞_필터의_헤더는_지우지_않는다() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setHeader("X-Request-Id", "id-from-request-id-filter");
        FilterChain chain = (req, res) -> {
            res.getOutputStream().write("쓰다 만 응답".getBytes(StandardCharsets.UTF_8));
            throw new RequestBodyTooLargeException();
        };

        filter.doFilter(chunked(new byte[10]), response, chain);

        assertTooLarge(response);
        assertThat(response.getContentAsString()).as("쓰다 만 응답이 남지 않는다").doesNotContain("쓰다 만 응답");
        assertThat(response.getHeader("X-Request-Id")).isEqualTo("id-from-request-id-filter");
    }

    @Test
    void 체인이_getWriter로_쓰던_응답도_초과_예외가_나면_413이다() throws Exception {
        TomcatLikeResponse response = new TomcatLikeResponse();
        FilterChain chain = (req, res) -> {
            res.getWriter().write("쓰다 만 응답");
            throw new RequestBodyTooLargeException();
        };

        filter.doFilter(chunked(new byte[10]), response, chain);

        assertTooLarge(response);
        // 쓰는 쪽(writer)의 문자 인코딩은 이미 정해져 있다. 한글이 깨지지 않고 스트림으로 쓴 것과 같은 JSON이어야 한다
        assertThat(objectMapper
                        .readTree(response.getContentAsByteArray())
                        .path("message")
                        .asString())
                .isEqualTo(ErrorCode.REQUEST_BODY_TOO_LARGE.getMessage());
    }

    @Test
    void 체인_안_필터가_던진_Tomcat_폼_파싱의_413도_같은_413이다() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        ServletException wrapped =
                new ServletException("Request processing failed", new InvalidParameterException("초과", 413));

        filter.doFilter(chunked(new byte[10]), response, throwing(wrapped));

        assertTooLarge(response);
    }

    @Test
    void 응답이_이미_나갔으면_413을_쓰지_않고_예외를_삼킨다() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setCommitted(true);

        filter.doFilter(chunked(new byte[10]), response, throwing(new RequestBodyTooLargeException()));

        assertThat(response.getStatus()).as("이미 나간 상태 코드를 바꾸지 않는다").isEqualTo(200);
        assertThat(response.getContentAsByteArray()).isEmpty();
    }

    @Test
    void 초과와_상관없는_예외는_그대로_던진다() {
        IllegalStateException failure = new IllegalStateException("다른 문제");

        assertThatThrownBy(
                        () -> filter.doFilter(chunked(new byte[10]), new MockHttpServletResponse(), throwing(failure)))
                .isSameAs(failure);
    }

    @Test
    void Tomcat_폼_파싱의_400은_초과가_아니므로_그대로_던진다() {
        InvalidParameterException failure = new InvalidParameterException("잘못된 인코딩", 400);

        assertThatThrownBy(
                        () -> filter.doFilter(chunked(new byte[10]), new MockHttpServletResponse(), throwing(failure)))
                .isSameAs(failure);
    }

    private void assertTooLarge(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentType()).startsWith("application/json");
        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(body.path("code").asString()).isEqualTo("REQUEST_BODY_TOO_LARGE");
        assertThat(body.path("message").asString()).isNotBlank();
        assertThat(body.size()).as("응답 필드 수").isEqualTo(2);
    }

    /**
     * Tomcat처럼 getWriter() 뒤의 getOutputStream()을 거절한다. resetBuffer()도 getWriter()를 불렀다는 기록을 지우지 않는다(Tomcat
     * Response.resetBuffer(false)). MockHttpServletResponse는 둘을 섞어 써도 막지 않는다.
     */
    private static final class TomcatLikeResponse extends MockHttpServletResponse {

        private boolean writerUsed;

        @Override
        public PrintWriter getWriter() throws UnsupportedEncodingException {
            writerUsed = true;
            return super.getWriter();
        }

        @Override
        public ServletOutputStream getOutputStream() {
            if (writerUsed) {
                throw new IllegalStateException("getWriter()를 이미 불러서 getOutputStream()은 쓸 수 없다");
            }
            return super.getOutputStream();
        }
    }

    /** Content-Length 없이 보낸 요청이다. */
    private static MockHttpServletRequest chunked(byte[] content) {
        MockHttpServletRequest request = new MockHttpServletRequest() {
            @Override
            public long getContentLengthLong() {
                return -1;
            }

            @Override
            public int getContentLength() {
                return -1;
            }
        };
        request.setContent(content);
        return request;
    }

    /** 체인 안에서 이 예외가 난다. 검사 예외도 종류를 가리지 않고 그대로 던진다. */
    private static FilterChain throwing(Throwable failure) {
        return (request, response) -> RequestBodyLimitFilterTest.<RuntimeException>sneakyThrow(failure);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
