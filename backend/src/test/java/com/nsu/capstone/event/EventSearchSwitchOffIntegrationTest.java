package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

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

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "/api/v1/events?size=abc",
        "/api/v1/events?regionCode=99",
        "/api/v1/events/region-counts?regionCode=99",
        "/api/v1/events/region-counts?startDateFrom=2026-1-1"
    })
    @DisplayName("틀린 파라미터를 보내도 파라미터 검사보다 먼저 503이다")
    void unavailableBeforeParameterValidation(String uri) throws Exception {
        mockMvc.perform(get(uri).header("Authorization", bearer(partner)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EVENT_SEARCH_UNAVAILABLE"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/v1/events", "/api/v1/events/region-counts"})
    @DisplayName("토큰이 없으면 401이다")
    void withoutTokenIsUnauthorized(String uri) throws Exception {
        mockMvc.perform(get(uri)).andExpect(status().isUnauthorized());
    }

    private ResultActions update(String id, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + id)
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private Map<String, Object> bodyWith(String visibility) {
        Map<String, Object> body = validBody();
        body.put("visibility", visibility);
        return body;
    }

    private String visibilityOf(String id) throws Exception {
        return objectMapper
                .readTree(mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("visibility")
                .asString();
    }

    private long revisionOf(String id) throws Exception {
        return objectMapper
                .readTree(mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("revision")
                .asLong();
    }

    @ParameterizedTest(name = "revision {0}")
    @ValueSource(strings = {"없음", "null"})
    @DisplayName("revision 없이 PRIVATE 행사를 PUBLIC으로 바꾸면 400 VALIDATION_ERROR이고 행사는 PRIVATE 그대로다")
    void publishingWithoutRevisionIsRejected(String revision) throws Exception {
        String id = registeredId(bodyWith("PRIVATE"));
        Map<String, Object> body = bodyWith("PUBLIC");
        if (revision.equals("null")) {
            body.put("revision", null);
        }

        update(id, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(visibilityOf(id)).isEqualTo("PRIVATE");
    }

    @Test
    @DisplayName("revision을 보내면 PRIVATE → PUBLIC이 200이고, PUBLIC → PRIVATE과 같은 공개 범위는 revision 없이도 200이다")
    void otherTransitionsAreNotBlocked() throws Exception {
        String id = registeredId(bodyWith("PRIVATE"));
        Map<String, Object> keepPrivate = bodyWith("PRIVATE");
        update(id, keepPrivate).andExpect(status().isOk());

        Map<String, Object> publish = bodyWith("PUBLIC");
        publish.put("revision", revisionOf(id));
        update(id, publish).andExpect(status().isOk());
        assertThat(visibilityOf(id)).isEqualTo("PUBLIC");

        update(id, bodyWith("PUBLIC")).andExpect(status().isOk());
        update(id, bodyWith("PRIVATE")).andExpect(status().isOk());
        assertThat(visibilityOf(id)).isEqualTo("PRIVATE");
    }

    @Test
    @DisplayName("취소한 행사는 409 EVENT_CANCELLED가 먼저다")
    void cancelledComesBeforePublishCheck() throws Exception {
        String id = registeredId(bodyWith("PRIVATE"));
        mockMvc.perform(put("/api/v1/events/" + id + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());

        update(id, bodyWith("PUBLIC"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_CANCELLED"));
    }

    @Test
    @DisplayName("시작한 행사는 409 EVENT_ALREADY_STARTED가 먼저다")
    void startedComesBeforePublishCheck() throws Exception {
        String id = registeredId(bodyWith("PRIVATE"));
        clock.set(Instant.parse("2026-11-06T09:30:00Z"));

        update(id, bodyWith("PUBLIC"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_ALREADY_STARTED"));
    }

    @Test
    @DisplayName("본문의 시작이 지났어도 공개 전환 거절이 400 EVENT_START_IN_PAST보다 먼저다")
    void publishCheckComesBeforeStartInPast() throws Exception {
        String id = registeredId(bodyWith("PRIVATE"));
        Map<String, Object> body = bodyWith("PUBLIC");
        body.put("startDate", "2026-10-01");
        body.put("endDate", "2026-10-01");

        update(id, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("지역별 행사 수도 503 EVENT_SEARCH_UNAVAILABLE이다")
    void regionCountsIsUnavailable() throws Exception {
        mockMvc.perform(get("/api/v1/events/region-counts").header("Authorization", bearer(partner)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EVENT_SEARCH_UNAVAILABLE"));
    }
}
