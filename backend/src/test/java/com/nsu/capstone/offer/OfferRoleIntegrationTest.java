package com.nsu.capstone.offer;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 역할 규칙(계약 22 §1). 역할(403)이 본문·경로 값 검사(400)보다 앞이다. */
class OfferRoleIntegrationTest extends OfferIntegrationTestBase {

    private final String eventId = UUID.randomUUID().toString();

    @Test
    void 지원은_EVENT_PARTNER가_하면_403이다() throws Exception {
        mockMvc.perform(post("/api/v1/events/" + eventId + "/applications")
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void 섭외_요청은_ARTIST가_하면_403이다() throws Exception {
        mockMvc.perform(post("/api/v1/events/" + eventId + "/offers")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void 행사의_섭외_건_목록은_ARTIST가_보면_403이다() throws Exception {
        mockMvc.perform(get("/api/v1/events/" + eventId + "/offers").header("Authorization", bearer(artist)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void 내_섭외_건_목록은_EVENT_PARTNER가_보면_403이다() throws Exception {
        mockMvc.perform(get("/api/v1/me/offers").header("Authorization", bearer(partner)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }
}
