package com.nsu.capstone.comment;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 토큰 없이 부르면 6개 모두 401 AUTHENTICATION_REQUIRED다(10 행사 댓글 API §7.1, 토큰 검사가 가장 먼저다). */
class CommentAuthenticationIntegrationTest extends CommentIntegrationTestBase {

    private static final String ID = "0192f3a4-0000-7000-8000-000000000001";
    private static final String BODY = "{\"body\":\"본문\"}";

    @Test
    void 토큰이_없으면_댓글_API_여섯_개_모두_401이다() throws Exception {
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
            post("/api/v1/events/" + ID + "/comments")
                    .contentType(APPLICATION_JSON)
                    .content(BODY),
            get("/api/v1/events/" + ID + "/comments"),
            get("/api/v1/comments/" + ID + "/replies"),
            post("/api/v1/comments/" + ID + "/replies")
                    .contentType(APPLICATION_JSON)
                    .content(BODY),
            put("/api/v1/comments/" + ID).contentType(APPLICATION_JSON).content(BODY),
            delete("/api/v1/comments/" + ID)
        }) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        }
    }
}
