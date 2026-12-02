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

    @Test
    void 상한_1ms는_통과한다() {
        assertThatCode(() -> new EventRegistrationProperties(Duration.ofMillis(1)))
                .doesNotThrowAnyException();
    }
}
