package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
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
}
