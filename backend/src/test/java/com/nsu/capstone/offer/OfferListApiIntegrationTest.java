package com.nsu.capstone.offer;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 두 목록(계약 22 §3). */
class OfferListApiIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void 등록자는_행사의_섭외_건을_아티스트_카드와_Trust_Profile과_함께_본다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");

        eventOffers(partner, eventId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(offerId.toString()))
                .andExpect(jsonPath("$.items[0].eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.items[0].artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.items[0].initiator").value("ARTIST"))
                .andExpect(jsonPath("$.items[0].status").value("SENT"))
                .andExpect(jsonPath("$.items[0].fee").value(500000))
                .andExpect(jsonPath("$.items[0].message").value("안녕하세요"))
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(false))
                .andExpect(jsonPath("$.items[0].artist.name").value("노을밴드"))
                .andExpect(jsonPath("$.items[0].trustProfile").isMap());
    }
}
