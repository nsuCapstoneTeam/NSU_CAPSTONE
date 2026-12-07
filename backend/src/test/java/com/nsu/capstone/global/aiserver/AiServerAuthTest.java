package com.nsu.capstone.global.aiserver;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Test
    void 토큰이_없으면_원격_http_주소도_받는다() {
        assertThatCode(() -> AiServerAuth.withoutToken().interceptorFor("http://ai.example.invalid:8000", PROPERTY))
                .doesNotThrowAnyException();
    }
}
