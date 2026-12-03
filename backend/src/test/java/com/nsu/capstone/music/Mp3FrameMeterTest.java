package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.OptionalLong;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class Mp3FrameMeterTest {

    private final Mp3FrameMeter meter = new Mp3FrameMeter(1024 * 1024);

    @Test
    void MPEG1_Layer_III_프레임의_샘플_수를_모두_더해_길이를_잰다() throws IOException {
        byte[] audio =
                Mp3Frames.repeat(Mp3Frames.frame(Mp3Frames.MPEG1_128K_44K, Mp3Frames.MPEG1_128K_44K_LENGTH), 100);

        assertThat(measure(audio)).hasValue(100L * 1152 * 1_000_000 / 44_100);
    }

    @Test
    void MPEG2_Layer_III는_프레임당_576샘플로_잰다() throws IOException {
        byte[] audio = Mp3Frames.repeat(
                Mp3Frames.frame(Mp3Frames.MPEG2_64K_22K_MONO, Mp3Frames.MPEG2_64K_22K_MONO_LENGTH), 200);

        assertThat(measure(audio)).hasValue(200L * 576 * 1_000_000 / 22_050);
    }

    @Test
    void MPEG2_5_Layer_III도_잰다() throws IOException {
        byte[] audio = Mp3Frames.repeat(
                Mp3Frames.frame(Mp3Frames.MPEG25_64K_11K_MONO, Mp3Frames.MPEG25_64K_11K_MONO_LENGTH), 100);

        assertThat(measure(audio)).hasValue(100L * 576 * 1_000_000 / 11_025);
    }

    @Test
    void 도중에_샘플레이트가_바뀌면_받지_않는다() throws IOException {
        byte[] at48k = Mp3Frames.frame(new byte[] {(byte) 0xFF, (byte) 0xFB, (byte) 0x94, 0x00}, 384);
        byte[] audio = Mp3Frames.concat(mpeg1(10), at48k);

        assertThat(measure(audio)).isEmpty();
    }

    @Test
    void 마지막_프레임이_잘려_있으면_받지_않는다() throws IOException {
        byte[] whole = mpeg1(10);
        byte[] audio = Arrays.copyOf(whole, whole.length - 1);

        assertThat(measure(audio)).isEmpty();
    }

    @Test
    void 끝의_ID3v1_태그는_길이에_넣지_않고_받는다() throws IOException {
        byte[] id3v1 = Mp3Frames.frame(new byte[] {'T', 'A', 'G'}, 128);

        assertThat(measure(Mp3Frames.concat(mpeg1(10), id3v1))).hasValue(10L * 1152 * 1_000_000 / 44_100);
    }

    @Test
    void 앞의_ID3v2_3_태그는_건너뛴다() throws IOException {
        byte[] audio = Mp3Frames.concat(Mp3Frames.id3v2(3, 0, 300), mpeg1(10));

        assertThat(measure(audio)).hasValue(10L * 1152 * 1_000_000 / 44_100);
    }

    @Test
    void ID3v2_4_태그의_footer도_건너뛴다() throws IOException {
        byte[] audio = Mp3Frames.concat(Mp3Frames.id3v2(4, 0x10, 300), mpeg1(10));

        assertThat(measure(audio)).hasValue(10L * 1152 * 1_000_000 / 44_100);
    }

    @Test
    void 상한을_넘는_ID3v2_태그는_받지_않는다() throws IOException {
        byte[] audio = Mp3Frames.concat(Mp3Frames.id3v2(3, 0, 101), mpeg1(10));

        assertThat(new Mp3FrameMeter(100).measure(new ByteArrayInputStream(audio)))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Xing", "Info", "VBRI"})
    void 첫_머리말_프레임은_세지_않는다(String marker) throws IOException {
        byte[] audio = Mp3Frames.concat(Mp3Frames.headerFrame(marker), mpeg1(10));

        assertThat(measure(audio)).hasValue(10L * 1152 * 1_000_000 / 44_100);
    }

    @Test
    void LAME_머리말의_인코더_지연과_끝_패딩을_뺀다() throws IOException {
        byte[] audio = Mp3Frames.concat(Mp3Frames.lameFrame(576, 1000), mpeg1(10));

        assertThat(measure(audio)).hasValue((10L * 1152 - 1576) * 1_000_000 / 44_100);
    }

    @Test
    void LAME_머리말의_CRC가_틀리면_지연과_패딩을_빼지_않는다() throws IOException {
        byte[] header = Mp3Frames.lameFrame(576, 1000);
        header[4 + 32 + 154] ^= 1;

        assertThat(measure(Mp3Frames.concat(header, mpeg1(10)))).hasValue(10L * 1152 * 1_000_000 / 44_100);
    }

    @Test
    void Xing_플래그_네_개가_모두_켜져_있지_않으면_지연과_패딩을_빼지_않는다() throws IOException {
        byte[] header = Mp3Frames.lameFrame(576, 1000, 0x07);

        assertThat(measure(Mp3Frames.concat(header, mpeg1(10)))).hasValue(10L * 1152 * 1_000_000 / 44_100);
    }

    @Test
    void 지연과_패딩이_센_샘플보다_크면_빼지_않는다() throws IOException {
        byte[] header = Mp3Frames.lameFrame(4095, 4095);

        assertThat(measure(Mp3Frames.concat(header, mpeg1(7)))).hasValue(7L * 1152 * 1_000_000 / 44_100);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "FF FB 00 00", // free format
                "FF FB F0 00", // 예약된 비트레이트 색인
                "FF FB 9C 00", // 예약된 샘플레이트 색인
                "FF EB 90 00", // 예약된 MPEG 버전
                "FF FD 90 00", // Layer II
            })
    void Layer_III가_아니거나_free_format과_예약_값인_프레임은_받지_않는다(String header) throws IOException {
        byte[] audio =
                Mp3Frames.repeat(Mp3Frames.frame(HexFormat.ofDelimiter(" ").parseHex(header), 417), 10);

        assertThat(measure(audio)).isEmpty();
    }

    @Test
    void Xing_표식만_들어가고_플래그_칸이_없는_짧은_프레임은_받지_않는다() throws IOException {
        // MPEG-2 8kbps 22050Hz 스테레오는 프레임이 26바이트이고 Xing 표식이 21번째 바이트에서 시작한다
        byte[] audio = Mp3Frames.frame(new byte[] {(byte) 0xFF, (byte) 0xF3, 0x10, 0x00}, 26);
        System.arraycopy("Xing".getBytes(StandardCharsets.US_ASCII), 0, audio, 4 + 17, 4);

        assertThat(measure(audio)).isEmpty();
    }

    @Test
    void 프레임_사이에_다른_바이트가_있으면_받지_않는다() throws IOException {
        assertThat(measure(Mp3Frames.concat(mpeg1(5), new byte[16], mpeg1(5)))).isEmpty();
    }

    @Test
    void 프레임이_하나도_없으면_받지_않는다() throws IOException {
        assertThat(measure(Mp3Frames.id3v2(3, 0, 10))).isEmpty();
    }

    /** 자원은 `music/mp3/generate.sh`가 LAME 3.100으로 만들고, 넷째 칸은 FFmpeg 6.1.2가 디코딩한 샘플 수다. */
    @ParameterizedTest
    @MethodSource("lameFixtures")
    void LAME이_만든_파일의_길이는_FFmpeg가_디코딩한_샘플_수와_같다(String name, int sampleRate, long decodedSamples) throws IOException {
        try (InputStream audio = new GZIPInputStream(resource(name + ".mp3.gz"))) {
            assertThat(meter.measure(audio)).hasValue(decodedSamples * 1_000_000 / sampleRate);
        }
    }

    static Stream<Arguments> lameFixtures() throws IOException {
        try (InputStream manifest = resource("manifest.tsv")) {
            return new String(manifest.readAllBytes(), StandardCharsets.UTF_8)
                            .lines()
                            .map(line -> line.split("\t"))
                            .map(cells -> Arguments.of(cells[0], Integer.parseInt(cells[1]), Long.parseLong(cells[3])))
                            .toList()
                            .stream();
        }
    }

    private static InputStream resource(String name) {
        return Mp3FrameMeterTest.class.getResourceAsStream("/music/mp3/" + name);
    }

    private static byte[] mpeg1(int frames) {
        return Mp3Frames.repeat(Mp3Frames.frame(Mp3Frames.MPEG1_128K_44K, Mp3Frames.MPEG1_128K_44K_LENGTH), frames);
    }

    private OptionalLong measure(byte[] audio) throws IOException {
        return meter.measure(new ByteArrayInputStream(audio));
    }
}
