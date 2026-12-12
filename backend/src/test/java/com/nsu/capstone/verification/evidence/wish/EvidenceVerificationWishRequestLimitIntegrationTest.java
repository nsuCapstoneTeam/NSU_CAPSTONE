package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 요청 한도(계약 21 §5 "증빙 확인 희망 항목" 한도, §10 저장 API "요청 한도"). 출시 값(연달아 10건, 30초마다 1건)을 다시 적는다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.evidence-verification-wish.capacity=10",
            "user-request-limit.budgets.evidence-verification-wish.refill-every=PT30S"
        })
class EvidenceVerificationWishRequestLimitIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 요청_한도_저장과_삭제를_섞은_11번째는_429이고_Retry_After는_30초_이하다() throws Exception {
        String token = bearer(artist);
        for (int i = 0; i < 3; i++) {
            // 한도보다 앞의 거절과 조회는 한도를 쓰지 않는다
            save(partner, "BUSINESS_REGISTRATION").andExpect(status().isForbidden());
            list(artist).andExpect(status().isOk());
        }

        // 값이 틀린 요청은 1회를 쓴다
        save(artist, "COPYRIGHT").andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_TYPE"));
        for (int i = 0; i < 7; i++) {
            remove(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
        }
        // 계정 상태 403도 1회를 쓴다
        changeStatus(artist, "SUSPENDED");
        mockMvc.perform(put(PATH + "/BUSINESS_REGISTRATION").header("Authorization", token))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mockMvc.perform(delete(PATH + "/BUSINESS_REGISTRATION").header("Authorization", token))
                .andExpect(status().isNoContent());

        String retryAfter = mockMvc.perform(put(PATH + "/BUSINESS_REGISTRATION").header("Authorization", token))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
                .andReturn()
                .getResponse()
                .getHeader("Retry-After");
        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 30);
        mockMvc.perform(delete(PATH + "/BUSINESS_REGISTRATION").header("Authorization", token))
                .andExpect(status().isTooManyRequests());
    }
}
