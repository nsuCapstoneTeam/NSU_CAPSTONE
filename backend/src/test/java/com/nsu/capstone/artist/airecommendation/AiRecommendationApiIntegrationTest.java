package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;

class AiRecommendationApiIntegrationTest extends AiRecommendationIntegrationTestBase {

    @Test
    void turningOnRecordsTheShownVersionAndTheConsentTime() throws Exception {
        clock.set(Instant.parse("2026-12-10T01:02:03.456789Z"));
        String on = """
                {"isTurnedOn": true, "consent": {"version": "v1", "consentedAt": "2026-12-10T10:02:03+09:00"},
                 "isRecommendationEnabled": false, "notRecommendableReasons": ["NO_RECOMMENDABLE_MUSIC"],
                 "revision": 1}
                """;

        turnOn(artist, "v1", 0).andExpect(status().isOk()).andExpect(content().json(on, JsonCompareMode.STRICT));

        getSetting(artist).andExpect(content().json(on, JsonCompareMode.STRICT));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT consented_at FROM ai_analysis_consents WHERE artist_id = ?",
                        OffsetDateTime.class,
                        artist.getId()))
                .isEqualTo(OffsetDateTime.parse("2026-12-10T01:02:03.456789Z"));
    }

    @Test
    void showsTheOffStateToAnArtistWhoNeverTurnedItOn() throws Exception {
        getSetting(artist).andExpect(status().isOk()).andExpect(content().json("""
                {"isTurnedOn": false, "consent": null, "isRecommendationEnabled": false,
                 "notRecommendableReasons": ["NOT_TURNED_ON", "NO_RECOMMENDABLE_MUSIC"], "revision": 0}
                """, JsonCompareMode.STRICT));
    }
}
