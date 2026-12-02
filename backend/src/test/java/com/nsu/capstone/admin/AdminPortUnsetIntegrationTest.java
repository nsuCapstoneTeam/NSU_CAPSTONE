package com.nsu.capstone.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;

/** 관리자 포트를 설정하지 않으면 관리자 API가 닫힌다(계약 12 §1.1). */
@TestPropertySource(properties = "admin.server.port=")
class AdminPortUnsetIntegrationTest extends EventIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60";

    @Test
    void 관리자_포트를_설정하지_않은_앱에서도_관리자_경로는_본문_없는_404다() throws Exception {
        mockMvc.perform(get(SUMMARY))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
        mockMvc.perform(get(SUMMARY).header(HttpHeaders.AUTHORIZATION, bearer(partner)))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }
}
