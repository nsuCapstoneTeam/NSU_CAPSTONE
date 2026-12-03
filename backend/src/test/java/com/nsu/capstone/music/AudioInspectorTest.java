package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.HexFormat;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AudioInspectorTest {

    @Test
    void ID3_태그로_시작하는_MP3도_받는다() throws IOException {
        byte[] audio = Mp3Frames.concat(Mp3Frames.id3v2(4, 0, 100), MusicFixtures.lameMp3("mpeg1-cbr"));

        assertThat(inspect(audio)).map(AudioFacts::format).contains(AudioFormat.MP3);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "52494646240800005741564566", // WAV
                "00000020667479704d344120", // M4A
                "fffd9000", // MPEG-1 Layer II
                "68656c6c6f20776f726c64", // 텍스트
                "" // 빈 파일
            })
    void MP3가_아닌_파일은_받지_않는다(String head) throws IOException {
        byte[] content = Mp3Frames.concat(HexFormat.of().parseHex(head), new byte[2000]);

        assertThat(inspect(content)).isEmpty();
    }

    /** Layer III 프레임 머리의 둘째 바이트는 MPEG 버전 셋과 CRC 유무로 여섯 가지다. 짝수가 CRC 있음이다. */
    @ParameterizedTest
    @CsvSource({
        "fffa9000, 417, 1152, 44100",
        "fffb9000, 417, 1152, 44100",
        "fff280c0, 208, 576, 22050",
        "fff380c0, 208, 576, 22050",
        "ffe280c0, 417, 576, 11025",
        "ffe380c0, 417, 576, 11025"
    })
    void ID3_태그_없이_Layer_III_프레임으로_시작하면_MP3로_잰다(String header, int length, long samples, int sampleRate)
            throws IOException {
        byte[] audio = Mp3Frames.repeat(Mp3Frames.frame(HexFormat.of().parseHex(header), length), 20);

        assertThat(inspect(audio)).contains(new AudioFacts(AudioFormat.MP3, 20 * samples * 1_000_000 / sampleRate));
    }

    private Optional<AudioFacts> inspect(byte[] content) throws IOException {
        return inspector.inspect(MusicFixtures.file(content));
    }

    private final AudioInspector inspector = new AudioInspector(new Mp3FrameMeter(1024 * 1024));

    /** MPEG-2.5 파일은 ID3 태그 없이 0xFFE3으로 시작한다. */
    @ParameterizedTest
    @CsvSource({"mpeg1-cbr, 100000, 44100", "mpeg2-vbr, 50000, 22050", "mpeg25-cbr, 30000, 11025"})
    void LAME이_만든_MP3는_MP3와_길이로_알아본다(String name, long samples, int sampleRate) throws IOException {
        assertThat(inspector.inspect(MusicFixtures.file(MusicFixtures.lameMp3(name))))
                .contains(new AudioFacts(AudioFormat.MP3, samples * 1_000_000 / sampleRate));
    }
}
