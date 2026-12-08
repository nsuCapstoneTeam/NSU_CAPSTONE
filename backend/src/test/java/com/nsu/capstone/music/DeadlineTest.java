package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 곡 쓰기 마감의 남은 시간. 마감 전에는 0이 되지 않는다(ADR music_upload/07 §5 D5). */
class DeadlineTest {

    private static final long NOW = 1_000_000_000L;

    @ParameterizedTest
    @CsvSource({"1, 1", "500000, 1", "1000000, 1", "1000001, 2"})
    void 마감_전의_남은_시간은_밀리초로_올린다(long remainingNanos, long expectedMillis) {
        assertThat(new Deadline(NOW + remainingNanos).remainingMillis(NOW)).isEqualTo(expectedMillis);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, -500000, -2000000})
    void 지난_마감의_남은_시간은_0_이하다(long remainingNanos) {
        assertThat(new Deadline(NOW + remainingNanos).remainingMillis(NOW)).isNotPositive();
    }
}
