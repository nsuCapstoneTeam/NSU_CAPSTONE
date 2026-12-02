package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DatabaseTimeoutValidationTest {

    private static final Duration SOCKET = Duration.ofSeconds(30);

    @ParameterizedTest
    @ValueSource(longs = {0, 6_000})
    void 문장_상한이_10초가_아니면_실제_값과_기대_값을_알리며_거절한다(long statementMillis) {
        assertThatThrownBy(() -> DatabaseTimeoutValidation.check(Duration.ofMillis(statementMillis), SOCKET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("statement_timeout")
                .hasMessageContaining("10000ms")
                .hasMessageContaining("현재 " + statementMillis + "ms");
    }
}
