package com.nsu.capstone.global.aiserver;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

class AiServerAuthTest {

    private static final String PROPERTY = "recommendation.ai.base-url";

    private final AiServerAuth withToken = new AiServerAuth(HEX_TOKEN);

    @Test
    void 토큰이_있으면_원격_http_주소를_거절하고_메시지에는_속성_이름만_담는다() {
        assertThatThrownBy(() -> withToken.interceptorFor("http://ai.example.invalid:8000", PROPERTY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PROPERTY)
                .hasMessageContaining("https")
                .hasMessageNotContaining("ai.example.invalid")
                .hasMessageNotContaining(HEX_TOKEN)
                .hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://ai.example.invalid", "http://127.0.0.1:8000", "http://localhost:8000", "", "  "})
    void 토큰이_있어도_https와_이_컴퓨터의_http와_빈_주소는_받는다(String baseUrl) {
        assertThatCode(() -> withToken.interceptorFor(baseUrl, PROPERTY)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://ai:8000",
                "http://127.0.0.2:8000",
                "http://localhost.example.invalid",
                "https:ai.example.invalid",
                "ai.example.invalid:8000",
                "https://ai example.invalid"
            })
    void 토큰이_있으면_이_컴퓨터가_아닌_http와_읽을_수_없는_주소도_거절한다(String baseUrl) {
        assertThatThrownBy(() -> withToken.interceptorFor(baseUrl, PROPERTY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PROPERTY)
                .hasMessageNotContaining("invalid")
                .hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://other.example.invalid/internal/v1/recommendations/search",
                "https://ai.example.invalid:8443/internal/v1/recommendations/search",
                "http://ai.example.invalid/internal/v1/recommendations/search"
            })
    void 확인한_주소와_scheme_host_port가_다른_요청에는_머리글을_붙이지_않는다(String requested) throws IOException {
        ClientHttpRequestInterceptor interceptor = withToken.interceptorFor("https://ai.example.invalid", PROPERTY);

        assertThat(authorizationSentTo(interceptor, requested)).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://ai.example.invalid/internal/v1/recommendations/search",
                "https://ai.example.invalid:443/internal/v1/recommendations/search",
                "HTTPS://AI.Example.Invalid/internal/v1/recommendations/search"
            })
    void 기본_포트와_대소문자만_다른_같은_주소에는_머리글을_붙인다(String requested) throws IOException {
        ClientHttpRequestInterceptor interceptor = withToken.interceptorFor("https://ai.example.invalid", PROPERTY);

        assertThat(authorizationSentTo(interceptor, requested)).isEqualTo("Bearer " + HEX_TOKEN);
    }

    private static String authorizationSentTo(ClientHttpRequestInterceptor interceptor, String requested)
            throws IOException {
        MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.POST, URI.create(requested));
        interceptor
                .intercept(request, new byte[0], (sent, body) -> new MockClientHttpResponse(new byte[0], HttpStatus.OK))
                .close();
        return request.getHeaders().getFirst("Authorization");
    }

    @Test
    void 토큰이_없으면_원격_http_주소도_받는다() {
        assertThatCode(() -> AiServerAuth.withoutToken().interceptorFor("http://ai.example.invalid:8000", PROPERTY))
                .doesNotThrowAnyException();
    }
}
