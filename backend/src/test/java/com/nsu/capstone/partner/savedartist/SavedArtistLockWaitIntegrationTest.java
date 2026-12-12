package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

/** 잠금 대기(계약 18 §10 저장 API "잠금 대기", §6.2). 잠금 하나를 3초 안에 잡지 못하면 503이고 아무것도 바뀌지 않는다. */
class SavedArtistLockWaitIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 잠금_대기_다른_연결이_호출자_users_행을_쥐면_저장은_503_SAVED_ARTIST_BUSY이고_행이_없다() throws Exception {
        try (HeldLock holder =
                new HeldLock("SELECT 1 FROM users WHERE id = '" + partner.getId() + "' FOR NO KEY UPDATE")) {
            assertBusy();
        }
        assertThat(rows(partner)).isZero();
    }

    @Test
    void 잠금_대기_다른_연결이_같은_EVENT_PARTNER별_잠금을_쥐면_저장은_503_SAVED_ARTIST_BUSY이고_행이_없다() throws Exception {
        try (HeldLock holder = new HeldLock(
                "SELECT pg_advisory_xact_lock(hashtextextended('saved_artists:' || '" + partner.getId() + "', 0))")) {
            assertBusy();
        }
        assertThat(rows(partner)).isZero();
    }

    private void assertBusy() throws Exception {
        long started = System.nanoTime();
        save(partner, artist)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SAVED_ARTIST_BUSY"))
                .andExpect(header().doesNotExist("Retry-After"));
        assertThat((System.nanoTime() - started) / 1_000_000).as("약 3초 뒤").isBetween(2_500L, 8_000L);
    }
}
