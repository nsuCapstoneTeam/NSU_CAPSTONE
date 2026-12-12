package com.nsu.capstone.verification.identity;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;

/** 계약 08 §2.1, §10 "상태 조회" 행. */
class IdentityVerificationStatusApiIntegrationTest extends IdentityVerificationApiIntegrationTestBase {

    private void recordVerifiedAt(Instant verifiedAt) {
        UUID attempt = insertAttempt(artist, "VERIFIED");
        insertRecord(artist, attempt, "SANDBOX", null);
        jdbcTemplate.update(
                "UPDATE identity_verifications SET verified_at = ? WHERE user_id = ?",
                OffsetDateTime.ofInstant(verifiedAt, ZoneOffset.UTC),
                artist.getId());
    }

    @Test
    void 확인_전에는_isVerified_false와_verifiedAt_null을_키_생략_없이_준다() throws Exception {
        getStatus(artist)
                .andExpect(status().isOk())
                .andExpect(content().json("{\"isVerified\":false,\"verifiedAt\":null}", JsonCompareMode.STRICT));
    }

    @Test
    void 확인_뒤에는_isVerified_true와_초_단위_플러스_09시_시각을_준다() throws Exception {
        recordVerifiedAt(Instant.parse("2026-11-17T05:03:12.987Z"));

        getStatus(artist)
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(
                                "{\"isVerified\":true,\"verifiedAt\":\"2026-11-17T14:03:12+09:00\"}",
                                JsonCompareMode.STRICT));
    }

    @Test
    void 정지한_계정에도_본인_기록을_보여_주고_탈퇴한_계정의_토큰은_401이다() throws Exception {
        recordVerifiedAt(Instant.parse("2026-11-17T05:03:12Z"));
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());

        getStatus(artist)
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(
                                "{\"isVerified\":true,\"verifiedAt\":\"2026-11-17T14:03:12+09:00\"}",
                                JsonCompareMode.STRICT));

        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", artist.getId());
        getStatus(artist).andExpect(status().isUnauthorized());
    }
}
