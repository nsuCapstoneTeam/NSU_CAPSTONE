package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AudioUrlResponseTest {

    @Test
    void keepsTheSignedUrlOutOfToString() {
        AudioUrlResponse response = new AudioUrlResponse(
                "https://storage.test/song?X-Amz-Signature=secret",
                "2026-12-07T10:10:00+09:00",
                RecommendationView.Availability.AVAILABLE);

        assertThat(response.toString())
                .doesNotContain("X-Amz-Signature")
                .contains("2026-12-07T10:10:00+09:00", "AVAILABLE");
    }
}
