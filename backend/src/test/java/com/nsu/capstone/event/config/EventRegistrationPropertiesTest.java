package com.nsu.capstone.event.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 행사 등록 DB 상한의 범위(docs/adr/db_timeouts/00 테스트 기준 8-1). */
class EventRegistrationPropertiesTest {

    @Test
    void 상한이_1ms보다_짧으면_0ms로_해제되지_않게_거절한다() {
        assertThatThrownBy(() -> new EventRegistrationProperties(Duration.ofNanos(500_000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("event.registration.db-timeout");
    }

    @ParameterizedTest
    @ValueSource(longs = {5_001, 60_000})
    void 상한이_5초보다_길면_거절한다(long millis) {
        assertThatThrownBy(() -> new EventRegistrationProperties(Duration.ofMillis(millis)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("event.registration.db-timeout");
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 5_000})
    void 범위의_양_끝은_통과한다(long millis) {
        assertThatCode(() -> new EventRegistrationProperties(Duration.ofMillis(millis)))
                .doesNotThrowAnyException();
    }
}
