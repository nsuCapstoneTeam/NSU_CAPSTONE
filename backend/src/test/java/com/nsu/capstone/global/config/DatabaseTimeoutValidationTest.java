package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DatabaseTimeoutValidationTest {

    private static final Duration STATEMENT = Duration.ofSeconds(10);
    private static final Duration SOCKET = Duration.ofSeconds(30);

    @ParameterizedTest
    @CsvSource({"10000, 0", "6000, 12000", "10000, 30000000"})
    void 응답_대기_상한이_30초가_아니면_거절한다(long statementMillis, long socketMillis) {
        assertThatThrownBy(() -> DatabaseTimeoutValidation.check(
                        Duration.ofMillis(statementMillis), Duration.ofMillis(socketMillis)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB 시간 상한이 설정과 다르다");
    }

    @ParameterizedTest
    @ValueSource(longs = {30_000_000, 0})
    void 응답_대기_상한_거절_메시지는_실제_값과_기대_값을_담는다(long socketMillis) {
        assertThatThrownBy(() -> DatabaseTimeoutValidation.check(STATEMENT, Duration.ofMillis(socketMillis)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("socketTimeout")
                .hasMessageContaining("30000ms")
                .hasMessageContaining("현재 " + socketMillis + "ms");
    }

    @Test
    void 채택한_값은_통과한다() {
        assertThatCode(() -> DatabaseTimeoutValidation.check(STATEMENT, SOCKET)).doesNotThrowAnyException();
    }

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
