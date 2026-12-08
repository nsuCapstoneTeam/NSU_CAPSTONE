package com.nsu.capstone.event;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** 행사의 버전 revision(ADR event_management/07 결정 10, 03 행사 API §3.5·§5.4·§11). */
@DisplayName("행사 버전 API")
class EventRevisionApiIntegrationTest extends EventIntegrationTestBase {

    ResultActions update(String id, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + id)
                .header("Authorization", bearer(partner))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    ResultActions cancel(String id) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + id + "/cancellation").header("Authorization", bearer(partner)));
    }

    ResultActions view(String id) throws Exception {
        return mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)));
    }

    Map<String, Object> renamed(String name) {
        Map<String, Object> body = validBody();
        body.put("name", name);
        return body;
    }

    @Test
    @DisplayName("새 행사는 0이고, 내용을 바꾼 수정과 취소 뒤에 커지며, 다시 취소하면 그대로다")
    void revisionGrowsWithEveryChangeOfTheEvent() throws Exception {
        String id = registeredId(validBody());
        view(id).andExpect(jsonPath("$.revision").value(0));

        update(id, renamed("바꾼 이름"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1));
        view(id).andExpect(jsonPath("$.revision").value(1));
        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                .andExpect(jsonPath("$.items[0].revision").value(2));
    }
}
