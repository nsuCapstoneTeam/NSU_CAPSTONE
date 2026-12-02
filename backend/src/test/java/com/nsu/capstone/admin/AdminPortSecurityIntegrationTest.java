package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.access.WebInvocationPrivilegeEvaluator;

/** 포트로 가르는 두 보안 체인(계약 12 §1.1·§1.3·§1.4, ADR admin_system/00 4·6번). */
class AdminPortSecurityIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60";

    private static final Authentication ANONYMOUS = new AnonymousAuthenticationToken(
            "anonymous-key", "anonymous", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

    @Autowired
    private WebInvocationPrivilegeEvaluator privilegeEvaluator;

    @Test
    void 관리자_포트로_키_없이_부르면_401_AUTHENTICATION_REQUIRED다() throws Exception {
        mockMvc.perform(get(SUMMARY).with(adminPort()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    /** 권한 평가용 가짜 요청에는 소켓이 없다. 매처가 예외를 내면 모든 경로의 권한 평가가 깨진다. */
    @Test
    void 소켓_없는_가짜_요청의_권한_평가가_예외_없이_관리자_경로를_거절한다() {
        assertThat(privilegeEvaluator.isAllowed(null, SUMMARY, "GET", ANONYMOUS))
                .isFalse();
    }

    @Test
    void 공개_포트로_온_관리자_경로는_본문_없는_404다() throws Exception {
        mockMvc.perform(get(SUMMARY))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }
}
