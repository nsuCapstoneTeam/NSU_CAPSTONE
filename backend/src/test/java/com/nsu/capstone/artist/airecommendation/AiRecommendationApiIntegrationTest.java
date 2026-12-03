package com.nsu.capstone.artist.airecommendation;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;

class AiRecommendationApiIntegrationTest extends AiRecommendationIntegrationTestBase {

    @Test
    void showsTheOffStateToAnArtistWhoNeverTurnedItOn() throws Exception {
        getSetting(artist).andExpect(status().isOk()).andExpect(content().json("""
                {"isTurnedOn": false, "consent": null, "isRecommendationEnabled": false,
                 "notRecommendableReasons": ["NOT_TURNED_ON", "NO_RECOMMENDABLE_MUSIC"], "revision": 0}
                """, JsonCompareMode.STRICT));
    }
}
