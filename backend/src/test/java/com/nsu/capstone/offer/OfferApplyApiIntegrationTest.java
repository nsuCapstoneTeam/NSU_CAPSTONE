package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 지원(계약 22 §2.1, §2.4). */
class OfferApplyApiIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void 아티스트가_공개_행사에_지원하면_201이고_보냄_상태의_섭외_건이_생긴다() throws Exception {
        UUID eventId = newEvent();

        apply(artist, eventId, "{\"fee\": 500000, \"message\": \"토요일 저녁 공연 가능합니다.\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.initiator").value("ARTIST"))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.fee").value(500000))
                .andExpect(jsonPath("$.message").value("토요일 저녁 공연 가능합니다."))
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.closedAt").doesNotExist())
                .andExpect(jsonPath("$.isEventUpdated").value(false));

        assertThat(offerRows()).isEqualTo(1);
    }
}
