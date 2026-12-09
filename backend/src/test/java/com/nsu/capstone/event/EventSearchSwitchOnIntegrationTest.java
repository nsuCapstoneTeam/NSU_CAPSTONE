package com.nsu.capstone.event;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 행사 찾기 공개 스위치 `event.search.enabled`를 켠 서버(15 §1, ADR event_management/07 결정 13). */
@DisplayName("행사 찾기 공개 스위치를 켠 서버")
class EventSearchSwitchOnIntegrationTest extends EventSearchTestBase {

    @ParameterizedTest(name = "revision {0}")
    @ValueSource(strings = {"없음", "null"})
    @DisplayName("행사 수정에 revision이 없거나 null이면 400 VALIDATION_ERROR이고 행사는 바뀌지 않는다")
    void updateWithoutRevisionIsRejected(String revision) throws Exception {
        String id = registeredId(validBody());
        Map<String, Object> body = validBody();
        body.put("name", "revision 없이 바꾼 이름");
        if (revision.equals("null")) {
            body.put("revision", null);
        }

        mockMvc.perform(put("/api/v1/events/" + id)
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get("/api/v1/events/" + id).header("Authorization", bearer(partner)))
                .andExpect(jsonPath("$.name").value("2026 가을 축제 1일차 밴드 공연"))
                .andExpect(jsonPath("$.revision").value(0));
    }

    @Test
    @DisplayName("행사 등록은 스위치와 관계없이 revision 없이 201이다")
    void registrationDoesNotNeedRevision() throws Exception {
        register(partner, validBody())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.revision").value(0));
    }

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
