package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 정리 작업 설정의 범위(ADR music_upload/09 §5). 범위 밖이면 서버를 띄우지 않는다. */
class DeletedMusicFileSweepPropertiesTest {

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1001})
    void 한_번에_맡는_곡_수가_1_이상_1000_이하가_아니면_막는다(int batchSize) {
        assertThatThrownBy(() -> new DeletedMusicFileSweepProperties(Duration.ofMinutes(1), batchSize))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("music.deleted-file-sweep.batch-size");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100, 1000})
    void 한_번에_맡는_곡_수가_범위_안이면_받는다(int batchSize) {
        assertThatCode(() -> new DeletedMusicFileSweepProperties(Duration.ofMinutes(1), batchSize))
                .doesNotThrowAnyException();
    }

    /** 실패한 곡을 1시간 안에 다시 맡는다(ADR music_upload/09 §5). 너무 짧으면 빌리기 UPDATE가 쉬지 않고 나간다. */
    @ParameterizedTest
    @ValueSource(strings = {"PT0.01S", "PT0.999S", "PT1H0.001S", "PT2H"})
    void 정리_주기가_1초보다_짧거나_1시간보다_길면_시작하지_않는다(String interval) {
        assertThatThrownBy(() -> new DeletedMusicFileSweepProperties(Duration.parse(interval), 100))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("music.deleted-file-sweep.interval");
    }

    /** 곡당 키 7개, DeleteObjects 한 번에 1,000개. 호출마다 api-call-timeout까지 걸리고 SQL·스레드 지연 여유 30초를 더한다. */
    @ParameterizedTest
    @CsvSource({"1, PT45S", "100, PT45S", "142, PT45S", "143, PT1M", "1000, PT2M15S"})
    void 인수_시간은_DeleteObjects_호출_수에_api_call_timeout을_곱하고_30초를_더한다(int batchSize, String lease) {
        assertThat(new DeletedMusicFileSweepProperties(Duration.ofMinutes(1), batchSize)
                        .claimLease(Duration.ofSeconds(15)))
                .isEqualTo(Duration.parse(lease));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT1S", "PT1M", "PT1H"})
    void 정리_주기가_1초와_1시간_사이면_시작한다(String interval) {
        assertThatCode(() -> new DeletedMusicFileSweepProperties(Duration.parse(interval), 100))
                .doesNotThrowAnyException();
    }
}
