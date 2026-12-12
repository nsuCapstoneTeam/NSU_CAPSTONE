package com.nsu.capstone.event;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 행사의 장소 주소 venueAddress를 HTTP로 등록·조회·수정하는 왕복(ADR event_management/09, 03 행사 API §3.1·§3.5·§11). */
@DisplayName("행사 장소 주소 API")
class EventVenueAddressApiIntegrationTest extends EventIntegrationTestBase {

    static final String ADDRESS = "서울 강남구 테헤란로 152";

    Map<String, Object> bodyWithAddress(Object address) {
        Map<String, Object> body = validBody();
        body.put("venueAddress", address);
        return body;
    }

    @Test
    @DisplayName("등록 응답·상세·내 행사 목록이 같은 주소를 돌려준다")
    void addressComesBackFromRegistrationDetailAndMyEvents() throws Exception {
        String registered = register(partner, bodyWithAddress(ADDRESS))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.venueAddress").value(ADDRESS))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = objectMapper.readTree(registered).get("id").asString();

        mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.venueAddress").value(ADDRESS));
        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].venueAddress").value(ADDRESS));
    }
}
