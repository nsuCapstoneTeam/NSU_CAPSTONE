package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class AiSearchPropertiesTest {

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:8000", "https://ai.example.com"})
    void acceptsAnAbsoluteHttpAddressWithoutAPath(String baseUrl) {
        assertThatCode(() -> withBaseUrl(baseUrl)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
            strings = {
                "",
                " ",
                "${RECOMMENDATION_AI_BASE_URL}",
                "ai.example.com",
                "/internal",
                "ftp://ai.example.com",
                "http:ai",
                "http://ai.example.com/",
                "http://ai.example.com/v1",
                "http://ai.example.com?key=secret",
                "http://ai.example.com#top",
                "http://user:secret@ai.example.com"
            })
    void refusesToStartWithAnyOtherAddressAndNeverRepeatsIt(String baseUrl) {
        assertThatThrownBy(() -> withBaseUrl(baseUrl))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recommendation.ai.base-url")
                .hasMessageNotContaining("secret")
                .hasNoCause();
    }

    private static AiSearchProperties withBaseUrl(String baseUrl) {
        return new AiSearchProperties(
                baseUrl, seconds(2), seconds(10), seconds(25), seconds(2), 100);
    }

    private static Duration seconds(long seconds) {
        return Duration.ofSeconds(seconds);
    }
}
