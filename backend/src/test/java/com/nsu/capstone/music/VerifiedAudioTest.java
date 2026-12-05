package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/** AI로 보내는 원본은 기록된 크기·SHA-256과 대조한 것뿐이다(ADR music_upload/06 §3·§8) */
class VerifiedAudioTest {

    private static final byte[] CONTENT = "원본 음원".getBytes(UTF_8);

    @Test
    void 크기와_SHA_256이_모두_같은_바이트만_원본으로_인정한다() throws NoSuchAlgorithmException {
        Sha256 sha256 = new Sha256(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(CONTENT)));

        assertThat(VerifiedAudio.verify(CONTENT, CONTENT.length, sha256))
                .hasValueSatisfying(audio -> assertThat(audio.getContent()).isEqualTo(CONTENT));
        assertThat(VerifiedAudio.verify(CONTENT, CONTENT.length + 1, sha256)).isEmpty();
        assertThat(VerifiedAudio.verify("다른 음원".getBytes(UTF_8), CONTENT.length, sha256))
                .isEmpty();
    }
}
