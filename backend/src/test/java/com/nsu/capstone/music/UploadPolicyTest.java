package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UploadPolicyTest {

    private static final long MAX_LICENSE_BYTES = 5 * 1024 * 1024;

    private final UploadPolicy policy =
            new UploadPolicy(Duration.ofSeconds(56), Duration.ofSeconds(60), MAX_LICENSE_BYTES);

    @ParameterizedTest
    @ValueSource(longs = {56_000_000, 58_123_456, 60_000_000})
    void 길이가_56초에서_60초면_통과한다(long micros) {
        AudioFacts audio = new AudioFacts(AudioFormat.MP3, micros);

        assertThat(policy.contentVerdict(Optional.of(audio), List.of()))
                .isEqualTo(new ContentVerdict.Accepted(audio, List.of()));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 55_999_999, 60_000_001, 180_000_000})
    void 길이가_범위_밖이면_거절한다(long micros) {
        assertThat(policy.contentVerdict(Optional.of(new AudioFacts(AudioFormat.MP3, micros)), List.of()))
                .isEqualTo(new ContentVerdict.Rejected(ErrorCode.AUDIO_DURATION_OUT_OF_RANGE));
    }

    @Test
    void 받는_음원_형식이_아니면_길이보다_먼저_거절한다() {
        assertThat(policy.contentVerdict(Optional.empty(), List.of()))
                .isEqualTo(new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_AUDIO_FORMAT));
    }
}
