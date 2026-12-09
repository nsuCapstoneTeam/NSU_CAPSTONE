package com.nsu.capstone.event;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 행사 찾기 공개 스위치 `event.search.enabled`를 켠 서버(15 §1, ADR event_management/07 결정 13). */
@DisplayName("행사 찾기 공개 스위치를 켠 서버")
class EventSearchSwitchOnIntegrationTest extends EventSearchTestBase {

    @Test
    @DisplayName("행사 찾기의 revision도 상세와 같다")
    void searchShowsTheSameRevision() throws Exception {
        String id = registeredId(validBody());
        Map<String, Object> body = validBody();
        body.put("name", "바꾼 이름");
        body.put("revision", 0);
        mockMvc.perform(put("/api/v1/events/" + id)
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/events").header("Authorization", bearer(partner)))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].revision").value(1));
    }
}
