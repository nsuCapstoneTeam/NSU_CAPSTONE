package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.application.CanViewPrivateEvent;
import com.nsu.capstone.identity.domain.User;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** PRIVATE 행사와 섭외 건(ADR offers/00 결정 6·11, D11, "원칙을 지키는 테스트" 1·14·15행). */
class OfferPrivateEventApiIntegrationTest extends OfferIntegrationTestBase {

    private static final String FEE_ONLY = "{\"fee\": 500000}";

    @MockitoSpyBean
    CanViewPrivateEvent seat;

    private JsonNode errorBody(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        ObjectNode body = (ObjectNode)
                objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
        body.remove("instance");
        body.remove("timestamp");
        body.remove("requestId");
        body.remove("path");
        return body;
    }

    private int edit(UUID eventId, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + eventId)
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    @Test
    void 판정을_못_넘는_아티스트의_지원은_없는_행사와_같은_404이고_상세_조회도_404다() throws Exception {
        UUID privateEvent = newPrivateEvent();

        JsonNode hidden = errorBody(apply(artist, privateEvent, FEE_ONLY).andExpect(status().isNotFound()));
        JsonNode missing = errorBody(apply(artist, UUID.randomUUID(), FEE_ONLY).andExpect(status().isNotFound()));

        assertThat(hidden).isEqualTo(missing);
        assertThat(hidden.get("code").asString()).isEqualTo("EVENT_NOT_FOUND");
        assertThat(offerRows()).isZero();
        mockMvc.perform(get("/api/v1/events/" + privateEvent).header("Authorization", bearer(artist)))
                .andExpect(status().isNotFound());
    }

    @Test
    void 판정_창구가_예외를_내도_지원은_같은_404다() throws Exception {
        UUID privateEvent = newPrivateEvent();
        matchPrivateEvents(artist);
        doThrow(new IllegalStateException("판정 조회 실패")).when(seat).canView(any(), any());

        apply(artist, privateEvent, FEE_ONLY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        assertThat(offerRows()).isZero();
    }

    @Test
    void 조건에_맞는_아티스트는_PRIVATE_행사에_지원할_수_있다() throws Exception {
        UUID privateEvent = newPrivateEvent();
        matchPrivateEvents(artist);

        apply(artist, privateEvent, FEE_ONLY).andExpect(status().isCreated());

        assertThat(offerRows()).isEqualTo(1);
    }

    @Test
    void 행사를_고치지_않으면_두_목록의_isEventUpdated는_false이고_고치면_true이며_아티스트_목록은_고친_값이다() throws Exception {
        UUID eventId = newEvent();
        apply(artist, eventId, FEE_ONLY).andExpect(status().isCreated());

        eventOffers(partner, eventId)
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(false));
        myOffers(artist).andExpect(jsonPath("$.items[0].isEventUpdated").value(false));

        Map<String, Object> body = validBody();
        body.put("name", "수정된 행사 이름");
        assertThat(edit(eventId, body)).isEqualTo(200);

        eventOffers(partner, eventId)
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(true));
        myOffers(artist)
                .andExpect(jsonPath("$.items[0].isEventUpdated").value(true))
                .andExpect(jsonPath("$.items[0].event.name").value("수정된 행사 이름"));
    }

    @Test
    void 끝난_섭외_건의_행사가_PRIVATE으로_바뀌면_판정을_못_넘는_아티스트는_장소와_선택정보를_못_본다() throws Exception {
        UUID eventId = newEvent();
        User matched = newArtist("matched@example.com");
        matchPrivateEvents(matched);
        User sentOnly = newArtist("sent@example.com");
        apply(artist, eventId, FEE_ONLY).andExpect(status().isCreated());
        apply(matched, eventId, FEE_ONLY).andExpect(status().isCreated());
        apply(sentOnly, eventId, FEE_ONLY).andExpect(status().isCreated());
        for (User ended : new User[] {artist, matched}) {
            UUID offerId = UUID.fromString(jdbcTemplate.queryForObject(
                    "SELECT id::text FROM offers WHERE artist_id = ?", String.class, ended.getId()));
            reject(partner, offerId).andExpect(status().isNoContent());
        }
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        body.put("venue", "새 장소");
        assertThat(edit(eventId, body)).isEqualTo(200);

        myOffers(artist)
                .andExpect(jsonPath("$.items[0].event.name").value("2026 가을 축제 1일차 밴드 공연"))
                .andExpect(jsonPath("$.items[0].event.regionCode").value("11680"))
                .andExpect(jsonPath("$.items[0].event.startDate").value("2026-11-06"))
                .andExpect(jsonPath("$.items[0].event.venue").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.items[0].event.details").value(org.hamcrest.Matchers.nullValue()));
        myOffers(matched)
                .andExpect(jsonPath("$.items[0].event.venue").value("새 장소"))
                .andExpect(jsonPath("$.items[0].event.details.rehearsal").value("공연 2시간 전 30분"));
        myOffers(sentOnly).andExpect(jsonPath("$.items[0].event.venue").value("새 장소"));

        String unfiltered = myOffers(artist).andReturn().getResponse().getContentAsString();
        String filtered = myOffers(artist, "eventId", eventId.toString())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(filtered).get("items"))
                .isEqualTo(objectMapper.readTree(unfiltered).get("items"));
    }

    @Test
    void PUBLIC_행사의_끝난_섭외_건은_그대로_모든_필드를_준다() throws Exception {
        UUID eventId = newEvent();
        apply(artist, eventId, FEE_ONLY).andExpect(status().isCreated());
        UUID offerId = UUID.fromString(jdbcTemplate.queryForObject(
                "SELECT id::text FROM offers WHERE artist_id = ?", String.class, artist.getId()));
        reject(partner, offerId).andExpect(status().isNoContent());

        myOffers(artist)
                .andExpect(jsonPath("$.items[0].event.venue").value("대운동장 특설 무대"))
                .andExpect(jsonPath("$.items[0].event.details.rehearsal").value("공연 2시간 전 30분"));
    }
}
