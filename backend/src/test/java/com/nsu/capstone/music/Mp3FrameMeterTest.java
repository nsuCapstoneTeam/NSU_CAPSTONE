package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class Mp3FrameMeterTest {

    private final Mp3FrameMeter meter = new Mp3FrameMeter(1024 * 1024);

    @Test
    void MPEG1_Layer_III_프레임의_샘플_수를_모두_더해_길이를_잰다() throws IOException {
        byte[] audio =
                Mp3Frames.repeat(Mp3Frames.frame(Mp3Frames.MPEG1_128K_44K, Mp3Frames.MPEG1_128K_44K_LENGTH), 100);

        assertThat(measure(audio)).hasValue(100L * 1152 * 1_000_000 / 44_100);
    }

    private OptionalLong measure(byte[] audio) throws IOException {
        return meter.measure(new ByteArrayInputStream(audio));
    }
}
