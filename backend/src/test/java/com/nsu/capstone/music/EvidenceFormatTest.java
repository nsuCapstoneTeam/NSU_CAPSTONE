package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.HexFormat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class EvidenceFormatTest {

    @ParameterizedTest
    @ValueSource(strings = {"68656c6c6f20776f726c64", "47494638396101000100", "504b03041400000008", ""})
    void 그_밖의_파일은_이름이_pdf여도_서류_형식이_아니다(String head) throws IOException {
        assertThat(EvidenceFormat.detect(MusicFixtures.file(HexFormat.of().parseHex(head))))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "PDF, 255044462d312e370a25e2e3cfd30a",
        "JPEG, ffd8ffe000104a46494600010100000100010000",
        "PNG, 89504e470d0a1a0a0000000d4948445200000001"
    })
    void PDF와_JPEG와_PNG는_앞부분_바이트로_알아본다(EvidenceFormat expected, String head) throws IOException {
        assertThat(EvidenceFormat.detect(MusicFixtures.file(HexFormat.of().parseHex(head))))
                .contains(expected);
    }
}
