package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** 조회 API(계약 21 §2, §10 "조회 API"). */
class EvidenceVerificationWishListApiIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 토큰이_없으면_401() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    }

    @Test
    void EVENT_PARTNER는_403_ACCESS_DENIED() throws Exception {
        list(partner)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void 항목은_01_4_3_순서로_나오고_wishedAt은_저장_시각을_초_단위_오프셋으로_나타낸다() throws Exception {
        insertRow(artist, "OFFICIAL_ACTIVITY", Instant.parse("2026-12-12T05:30:00Z"));
        insertRow(artist, "BUSINESS_REGISTRATION", Instant.parse("2026-12-12T05:31:38Z"));
        insertRow(artist, "PERFORMANCE_PARTICIPATION", Instant.parse("2026-12-12T05:32:05.123456Z"));

        list(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].verificationType").value("BUSINESS_REGISTRATION"))
                .andExpect(jsonPath("$.items[0].wishedAt").value("2026-12-12T14:31:38+09:00"))
                .andExpect(jsonPath("$.items[1].verificationType").value("PERFORMANCE_PARTICIPATION"))
                .andExpect(jsonPath("$.items[1].wishedAt").value("2026-12-12T14:32:05+09:00"))
                .andExpect(jsonPath("$.items[2].verificationType").value("OFFICIAL_ACTIVITY"))
                .andExpect(jsonPath("$.items[2].wishedAt").value("2026-12-12T14:30:00+09:00"));
    }

    @Test
    void 본인의_항목만_나온다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertRow(artist, "BUSINESS_REGISTRATION");
        insertRow(other, "OFFICIAL_ACTIVITY");

        list(artist)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].verificationType").value("BUSINESS_REGISTRATION"));
        list(other)
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].verificationType").value("OFFICIAL_ACTIVITY"));
    }

    @Test
    void 정지된_ARTIST의_유효한_토큰으로도_조회된다() throws Exception {
        insertRow(artist, "BUSINESS_REGISTRATION");
        String token = bearer(artist);
        changeStatus(artist, "SUSPENDED");

        mockMvc.perform(get(PATH).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].verificationType").value("BUSINESS_REGISTRATION"));
    }

    @Test
    void 응답은_캐시하지_않는다() throws Exception {
        list(artist).andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    @Test
    void 쿼리_파라미터는_읽지_않는다() throws Exception {
        insertRow(artist, "BUSINESS_REGISTRATION");
        String plain = list(artist).andReturn().getResponse().getContentAsString();

        String withQuery = mockMvc.perform(get(PATH)
                        .header("Authorization", bearer(artist))
                        .queryParam("verificationType", "OFFICIAL_ACTIVITY")
                        .queryParam("page", "1"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(withQuery).isEqualTo(plain);
    }

    @Test
    void 저장이_없으면_200과_빈_items() throws Exception {
        list(artist)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty());
    }
}
