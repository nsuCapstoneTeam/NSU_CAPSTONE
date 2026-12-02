package com.nsu.capstone.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

/** 포트로 가르는 두 보안 체인(계약 12 §1.1·§1.3·§1.4, ADR admin_system/00 4·6번). */
class AdminPortSecurityIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60";

    @Test
    void 공개_포트로_온_관리자_경로는_본문_없는_404다() throws Exception {
        mockMvc.perform(get(SUMMARY))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }
}
