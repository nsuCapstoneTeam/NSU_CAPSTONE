package com.nsu.capstone.event;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 행사 찾기 공개 스위치 `event.search.enabled`가 꺼진 서버(기본값, 15 §1·§7, ADR event_management/07 결정 13). */
@DisplayName("행사 찾기 공개 스위치가 꺼진 서버")
class EventSearchSwitchOffIntegrationTest extends EventIntegrationTestBase {

    @Test
    @DisplayName("행사 찾기는 503 EVENT_SEARCH_UNAVAILABLE이다")
    void searchIsUnavailable() throws Exception {
        mockMvc.perform(get("/api/v1/events").header("Authorization", bearer(partner)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EVENT_SEARCH_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("지금은 행사 찾기를 쓸 수 없습니다."));
    }

    @Test
    @DisplayName("지역별 행사 수도 503 EVENT_SEARCH_UNAVAILABLE이다")
    void regionCountsIsUnavailable() throws Exception {
        mockMvc.perform(get("/api/v1/events/region-counts").header("Authorization", bearer(partner)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EVENT_SEARCH_UNAVAILABLE"));
    }
}
