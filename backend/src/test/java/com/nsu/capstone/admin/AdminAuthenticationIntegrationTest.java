package com.nsu.capstone.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/** 관리자 포트의 운영자 키 인증(계약 12 §1.2·§1.3, ADR admin_system/00 5·6번). */
class AdminAuthenticationIntegrationTest extends AdminIntegrationTestBase {

    private static final String OUTSIDE_ADMIN = "/api/v1/users/me";

    @Test
    void 유효한_키로_관리자_경로_밖을_부르면_403_ACCESS_DENIED다() throws Exception {
        AdminTestKey key = issueKeyTo("octocat");

        mockMvc.perform(get(OUTSIDE_ADMIN).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }
}
