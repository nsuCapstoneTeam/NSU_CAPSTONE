package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class SignedAudioUrlTest {

    @Test
    void toString에_주소가_없다() {
        SignedAudioUrl signed = new SignedAudioUrl(
                "http://s3/bucket/key?X-Amz-Signature=abc123",
                Instant.parse("2026-12-07T01:00:00Z"),
                Instant.parse("2026-12-07T01:10:00Z"));

        assertThat(signed.toString()).doesNotContain("X-Amz-Signature").doesNotContain("abc123");
    }
}
