package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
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
}
