package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** 삭제 API(계약 21 §4, §10 "삭제 API"). */
class EvidenceVerificationWishRemoveApiIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 토큰이_없으면_401이고_EVENT_PARTNER는_403_ACCESS_DENIED() throws Exception {
        mockMvc.perform(delete(PATH + "/BUSINESS_REGISTRATION")).andExpect(status().isUnauthorized());
        remove(partner, "BUSINESS_REGISTRATION")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void 저장하지_않은_항목을_삭제해도_204다() throws Exception {
        remove(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
    }

    @Test
    void 받지_않는_값은_400_INVALID_VERIFICATION_TYPE이고_행이_바뀌지_않는다() throws Exception {
        save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());

        for (String raw : List.of("COPYRIGHT", "business_registration", "business-registration", "UNKNOWN_VALUE")) {
            remove(artist, raw)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_TYPE"));
        }

        assertThat(rows(artist)).isOne();
    }

    @Test
    void 계정_상태_SUSPENDED_ARTIST의_삭제는_204이고_행이_지워진다() throws Exception {
        save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
        String token = bearer(artist);
        changeStatus(artist, "SUSPENDED");

        mockMvc.perform(delete(PATH + "/BUSINESS_REGISTRATION").header("Authorization", token))
                .andExpect(status().isNoContent());

        assertThat(rows(artist)).isZero();
    }

    @Test
    void 한_아티스트의_삭제가_다른_아티스트의_같은_항목을_지우지_않는다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
        save(other, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());

        remove(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());

        assertThat(rows(artist)).isZero();
        assertThat(rows(other)).isOne();
    }

    @Test
    void 요청_본문은_읽지_않고_경로의_항목만_지운다() throws Exception {
        save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
        save(artist, "OFFICIAL_ACTIVITY").andExpect(status().isNoContent());

        mockMvc.perform(delete(PATH + "/OFFICIAL_ACTIVITY")
                        .header("Authorization", bearer(artist))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"verificationType\":\"BUSINESS_REGISTRATION\"}"))
                .andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForList(
                        "SELECT verification_type FROM evidence_verification_wishes WHERE artist_id = ?",
                        String.class,
                        artist.getId()))
                .containsExactly("BUSINESS_REGISTRATION");
    }

    @Test
    void 저장한_뒤_삭제하면_204이고_목록에서_빠진다() throws Exception {
        save(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());
        save(artist, "OFFICIAL_ACTIVITY").andExpect(status().isNoContent());

        remove(artist, "BUSINESS_REGISTRATION").andExpect(status().isNoContent());

        list(artist)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].verificationType").value("OFFICIAL_ACTIVITY"));
        assertThat(rows(artist)).isOne();
    }
}
