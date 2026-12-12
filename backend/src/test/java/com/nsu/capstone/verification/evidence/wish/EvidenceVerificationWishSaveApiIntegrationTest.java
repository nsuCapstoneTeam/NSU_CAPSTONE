package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** 저장 API(계약 21 §3, §10 "저장 API"). */
class EvidenceVerificationWishSaveApiIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 받지_않는_값은_400_INVALID_VERIFICATION_TYPE이고_행이_생기지_않으며_메시지에_받은_값이_없다() throws Exception {
        for (String raw : List.of(
                "IDENTITY",
                "EXTERNAL_ACCOUNT",
                "COPYRIGHT",
                "business_registration",
                "business-registration",
                "RIGHTS",
                "UNKNOWN_VALUE")) {
            save(artist, raw)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_TYPE"))
                    .andExpect(jsonPath("$.message").value("증빙 확인 항목 값이 올바르지 않습니다."));
        }

        assertThat(rows(artist)).isZero();
    }

    @Test
    void 토큰이_없으면_401() throws Exception {
        mockMvc.perform(put(PATH + "/BUSINESS_REGISTRATION")).andExpect(status().isUnauthorized());
    }

    @Test
    void EVENT_PARTNER는_403_ACCESS_DENIED이고_값이_틀려도_403이며_행이_생기지_않는다() throws Exception {
        for (String raw : List.of("BUSINESS_REGISTRATION", "COPYRIGHT")) {
            save(partner, raw)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM evidence_verification_wishes", Long.class))
                .isZero();
    }

    @Test
    void 멱등_같은_항목을_나중에_다시_저장하면_둘_다_204이고_행은_하나이며_wishedAt은_첫_시각이다() throws Exception {
        clock.set(Instant.parse("2026-12-12T05:31:38Z"));
        save(artist, "OFFICIAL_ACTIVITY").andExpect(status().isNoContent());
        clock.set(Instant.parse("2026-12-12T06:00:00Z"));

        save(artist, "OFFICIAL_ACTIVITY").andExpect(status().isNoContent());

        assertThat(rows(artist)).isOne();
        list(artist).andExpect(jsonPath("$.items[0].wishedAt").value("2026-12-12T14:31:38+09:00"));
    }

    @Test
    void 계정_상태_SUSPENDED_ARTIST의_저장은_403이고_정지_전에_저장한_행은_그대로다() throws Exception {
        save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
        String token = bearer(artist);
        changeStatus(artist, "SUSPENDED");

        for (String type : List.of("BUSINESS_REGISTRATION", "OFFICIAL_ACTIVITY")) {
            mockMvc.perform(put(PATH + "/" + type).header("Authorization", token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }

        assertThat(rows(artist)).isOne();
    }

    @Test
    void 요청_본문은_읽지_않는다() throws Exception {
        mockMvc.perform(put(PATH + "/OFFICIAL_ACTIVITY")
                        .header("Authorization", bearer(artist))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"verificationType\":\"BUSINESS_REGISTRATION\"}"))
                .andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForList(
                        "SELECT verification_type FROM evidence_verification_wishes WHERE artist_id = ?",
                        String.class,
                        artist.getId()))
                .containsExactly("OFFICIAL_ACTIVITY");
    }

    @Test
    void 첫_저장은_204이고_앱_시계의_시각으로_목록에_나온다() throws Exception {
        clock.set(Instant.parse("2026-12-12T05:31:38Z"));

        save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());

        list(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].verificationType").value("BUSINESS_REGISTRATION"))
                .andExpect(jsonPath("$.items[0].wishedAt").value("2026-12-12T14:31:38+09:00"));
    }
}
