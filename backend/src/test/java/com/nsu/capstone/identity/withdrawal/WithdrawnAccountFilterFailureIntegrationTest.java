package com.nsu.capstone.identity.withdrawal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.security.WithdrawnAccounts;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 계정 조회가 DB 오류로 실패하면 401이 아니라 500이다. 401이면 DB 장애 때 모든 화면이 로그아웃한다(ADR authentication/02 D3). */
class WithdrawnAccountFilterFailureIntegrationTest extends AccountWithdrawalIntegrationTestBase {

    @MockitoBean
    private WithdrawnAccounts accounts;

    @Test
    void DB_오류는_500이고_401이_아니다() throws Exception {
        when(accounts.isWithdrawnOrMissing(any(), any())).thenThrow(new DataAccessResourceFailureException("down"));

        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(partner)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));
    }
}
