package com.nsu.capstone.offer;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** 섭외 건이 있는 행사의 삭제(계약 03 §5.6, ADR offers/00 결정 8). */
class OfferEventDeleteIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void ACTIVE_아티스트의_섭외_건이_있는_행사는_삭제할_수_없다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");

        deleteEvent(eventId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_HAS_OFFERS"));

        assertNotDeleted(eventId);
    }

    private ResultActions deleteEvent(UUID eventId) throws Exception {
        return mockMvc.perform(delete("/api/v1/events/" + eventId).header("Authorization", bearer(partner)));
    }

    private void assertNotDeleted(UUID eventId) {
        org.assertj.core.api.Assertions.assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NULL FROM events WHERE id = ?", Boolean.class, eventId))
                .isTrue();
    }
}
