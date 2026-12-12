package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** 잠금 대기(계약 21 §10 저장·삭제 API "잠금 대기", §6.2). 잠금 하나를 3초 안에 잡지 못하면 503이고 아무것도 바뀌지 않는다. */
class EvidenceVerificationWishLockWaitIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 잠금_대기_다른_연결이_호출자_users_행을_쥐면_저장은_503_EVIDENCE_VERIFICATION_WISH_BUSY이고_행이_없다() throws Exception {
        try (HeldLock holder =
                new HeldLock("SELECT 1 FROM users WHERE id = '" + artist.getId() + "' FOR NO KEY UPDATE")) {
            assertBusy(() -> save(artist, "BUSINESS_REGISTRATION"));
        }
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 잠금_대기_다른_연결이_그_행을_쥐면_삭제는_503_EVIDENCE_VERIFICATION_WISH_BUSY이고_행이_그대로다() throws Exception {
        insertRow(artist, "BUSINESS_REGISTRATION");
        try (HeldLock holder = new HeldLock("SELECT 1 FROM evidence_verification_wishes WHERE artist_id = '"
                + artist.getId() + "' AND verification_type = 'BUSINESS_REGISTRATION' FOR UPDATE")) {
            assertBusy(() -> remove(artist, "BUSINESS_REGISTRATION"));
        }
        assertThat(rows(artist)).isOne();
    }

    /** 요청을 다른 스레드에서 보낸다. 상한이 없으면 잠금이 풀릴 때까지 돌아오지 않으므로 기다리는 시간을 제한한다. */
    private void assertBusy(Callable<ResultActions> request) throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            long started = System.nanoTime();
            ResultActions result = executor.submit(request).get(WAIT_SECONDS, TimeUnit.SECONDS);
            result.andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("EVIDENCE_VERIFICATION_WISH_BUSY"))
                    .andExpect(header().doesNotExist("Retry-After"));
            assertThat((System.nanoTime() - started) / 1_000_000).as("약 3초 뒤").isBetween(2_500L, 8_000L);
        } finally {
            executor.shutdownNow();
        }
    }
}
