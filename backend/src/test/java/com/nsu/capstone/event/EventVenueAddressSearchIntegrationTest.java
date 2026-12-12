package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 행사 찾기 목록의 장소 주소(ADR event_management/09 결정 4, 15 행사 찾기 §5·§6). */
@DisplayName("행사 장소 주소: 행사 찾기")
class EventVenueAddressSearchIntegrationTest extends EventSearchTestBase {

    static final String ADDRESS = "서울 강남구 테헤란로 152";

    @Test
    @DisplayName("목록 원소에 venueAddress가 항상 있고, 주소가 없으면 null이다")
    void everySearchItemCarriesTheAddressOrNull() throws Exception {
        Map<String, Object> withAddress = startingAt("2026-11-07", "18:00");
        withAddress.put("venueAddress", ADDRESS);
        String withId = registeredId(withAddress);
        String withoutId = registeredId(startingAt("2026-11-08", "18:00"));

        JsonNode items = json(search(partner).andExpect(status().isOk())).path("items");

        assertThat(items).hasSize(2);
        for (JsonNode item : items) {
            assertThat(item.has("venueAddress")).as("venueAddress 키").isTrue();
            if (item.path("id").asString().equals(withId)) {
                assertThat(item.path("venueAddress").asString()).isEqualTo(ADDRESS);
            } else {
                assertThat(item.path("id").asString()).isEqualTo(withoutId);
                assertThat(item.path("venueAddress").isNull()).isTrue();
            }
        }
    }

    @Test
    @DisplayName("PRIVATE 행사의 주소는 상세가 200인 아티스트에게만 나가고, 보지 못하는 사람의 목록·404에는 없다")
    void privateEventAddressFollowsTheExistingVisibilityRule() throws Exception {
        Map<String, Object> body = weddingOn("2026-11-07");
        body.put("venueAddress", ADDRESS);
        String id = registeredId(body);
        User artist = verifiedArtist("singer@example.com");
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");

        mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(artist)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venueAddress").value(ADDRESS));
        assertThat(json(search(artist).andExpect(status().isOk()))
                        .path("items")
                        .get(0)
                        .path("venueAddress")
                        .asString())
                .isEqualTo(ADDRESS);

        String hidden = mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(stranger)))
                .andExpect(status().isNotFound())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(hidden).doesNotContain(ADDRESS);
        assertThat(json(search(stranger).andExpect(status().isOk())).path("items"))
                .isEmpty();
    }

    @Test
    @DisplayName("지역별 행사 수에는 주소가 없다")
    void regionCountsDoNotCarryTheAddress() throws Exception {
        Map<String, Object> body = startingAt("2026-11-07", "18:00");
        body.put("venueAddress", ADDRESS);
        registeredId(body);

        String json = perform("/api/v1/events/region-counts", partner)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(json).doesNotContain("venueAddress").doesNotContain(ADDRESS);
    }
}
