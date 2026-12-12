package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 섭외 요청 보내기(계약 22 §2.2, §2.4). */
class OfferSendApiIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE = "\"fee\": 500000";

    @Test
    void 등록자가_아티스트에게_섭외_요청을_보내면_201이고_보냄_상태의_섭외_건이_생긴다() throws Exception {
        UUID eventId = newEvent();

        sendOffer(partner, eventId, offerBody(artist, FEE + ", \"message\": \"함께 무대에 서 주세요.\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.initiator").value("EVENT_PARTNER"))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.fee").value(500000))
                .andExpect(jsonPath("$.message").value("함께 무대에 서 주세요."))
                .andExpect(jsonPath("$.closedAt").doesNotExist())
                .andExpect(jsonPath("$.isEventUpdated").value(false));

        assertThat(offerRows()).isEqualTo(1);
    }
}
