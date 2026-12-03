package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class AiSearchPropertiesTest {

    private static final String URL = "http://127.0.0.1:8000";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://127.0.0.1:8000",
                "https://ai.example.com",
                "http://ai.example.com:1",
                "http://ai.example.com:65535"
            })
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
                "http://user:secret@ai.example.com",
                "http://ai.example.com:0",
                "http://ai.example.com:65536"
            })
    void refusesToStartWithAnyOtherAddressAndNeverRepeatsIt(String baseUrl) {
        assertThatThrownBy(() -> withBaseUrl(baseUrl))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recommendation.ai.base-url")
                .hasMessageNotContaining("secret")
                .hasNoCause();
    }

    @Test
    void refusesToStartWithATimeoutOrLimitThatCannotWork() {
        assertThatCode(() -> new AiSearchProperties(URL, seconds(2), seconds(10), seconds(12), seconds(2), 1))
                .doesNotThrowAnyException();

        assertRefused(
                "connect-timeout",
                () -> new AiSearchProperties(URL, seconds(0), seconds(10), seconds(25), seconds(2), 100));
        assertRefused(
                "read-timeout",
                () -> new AiSearchProperties(URL, seconds(2), seconds(-1), seconds(25), seconds(2), 100));
        assertRefused(
                "total-timeout",
                () -> new AiSearchProperties(URL, seconds(2), seconds(10), seconds(11), seconds(2), 100));
        assertRefused(
                "total-timeout", () -> new AiSearchProperties(URL, seconds(2), seconds(10), null, seconds(2), 100));
        assertRefused(
                "recheck-timeout",
                () -> new AiSearchProperties(URL, seconds(2), seconds(10), seconds(25), seconds(0), 100));
        assertRefused(
                "result-limit", () -> new AiSearchProperties(URL, seconds(2), seconds(10), seconds(25), seconds(2), 0));
    }

    private static void assertRefused(String property, ThrowingCallable create) {
        assertThatThrownBy(create)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recommendation.ai." + property);
    }

    private static AiSearchProperties withBaseUrl(String baseUrl) {
        return new AiSearchProperties(baseUrl, seconds(2), seconds(10), seconds(25), seconds(2), 100);
    }

    private static Duration seconds(long seconds) {
        return Duration.ofSeconds(seconds);
    }
}
