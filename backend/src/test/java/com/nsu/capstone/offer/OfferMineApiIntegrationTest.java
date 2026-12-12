package com.nsu.capstone.offer;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 아티스트의 내 섭외 건 목록(계약 22 §3.2). */
class OfferMineApiIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void 아티스트는_내_섭외_건을_행사_요약과_함께_본다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");

        myOffers(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(offerId.toString()))
                .andExpect(jsonPath("$.items[0].status").value("SENT"))
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(false))
                .andExpect(jsonPath("$.items[0].event.id").value(eventId.toString()))
                .andExpect(jsonPath("$.items[0].event.name").value("2026 가을 축제 1일차 밴드 공연"))
                .andExpect(jsonPath("$.items[0].event.status").value("OPEN"))
                .andExpect(jsonPath("$.items[0].event.visibility").value("PUBLIC"))
                .andExpect(jsonPath("$.items[0].event.startDate").value("2026-11-06"))
                .andExpect(jsonPath("$.items[0].event.startTime").value("18:00"))
                .andExpect(jsonPath("$.items[0].event.endDate").value("2026-11-06"))
                .andExpect(jsonPath("$.items[0].event.endTime").value("19:00"))
                .andExpect(jsonPath("$.items[0].event.performanceMinutes").value(40))
                .andExpect(jsonPath("$.items[0].event.regionCode").value("11680"))
                .andExpect(jsonPath("$.items[0].event.venue").value("대운동장 특설 무대"))
                .andExpect(jsonPath("$.items[0].event.details.rehearsal").value("공연 2시간 전 30분"))
                .andExpect(jsonPath("$.items[0].event.details.isPaProvided").value(true));
    }
}
