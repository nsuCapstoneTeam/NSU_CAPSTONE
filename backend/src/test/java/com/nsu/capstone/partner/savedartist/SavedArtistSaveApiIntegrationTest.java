package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 저장 API(계약 18 §3, §10 "저장 API"). */
class SavedArtistSaveApiIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 첫_저장은_204이고_앱_시계의_시각으로_목록에_나온다() throws Exception {
        clock.set(Instant.parse("2026-12-10T05:05:00Z"));

        save(partner, artist).andExpect(status().isNoContent());

        list(partner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.items[0].savedAt").value("2026-12-10T14:05:00+09:00"));
    }

    @Test
    void 역할_토큰이_없으면_401() throws Exception {
        mockMvc.perform(put(PATH + "/" + artist.getId())).andExpect(status().isUnauthorized());
    }

    @Test
    void 역할_ARTIST는_403_ACCESS_DENIED이고_행이_생기지_않는다() throws Exception {
        save(artist, newUser(UserRole.ARTIST, "another-artist@example.com"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(rows(artist)).isZero();
    }

    @Test
    void 형식_UUID가_아닌_값은_400_INVALID_ARTIST_ID() throws Exception {
        for (String raw : List.of("1-2-3-4-5", "not-a-uuid")) {
            save(partner, raw)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_ARTIST_ID"));
        }
    }

    @Test
    void 멱등_같은_저장을_두_번_하면_둘_다_204이고_행은_하나이며_savedAt은_첫_시각이다() throws Exception {
        clock.set(Instant.parse("2026-12-10T05:05:00Z"));
        save(partner, artist).andExpect(status().isNoContent());
        clock.set(Instant.parse("2026-12-10T06:00:00Z"));

        save(partner, artist).andExpect(status().isNoContent());

        assertThat(rows(partner)).isOne();
        list(partner).andExpect(jsonPath("$.items[0].savedAt").value("2026-12-10T14:05:00+09:00"));
    }

    @Test
    void 계정_상태_SUSPENDED_EVENT_PARTNER의_저장은_403_ACCESS_DENIED이고_없는_아티스트도_404가_아니라_403이다() throws Exception {
        changeStatus(partner, "SUSPENDED");

        save(partner, artist)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        save(partner, UUID.randomUUID().toString())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(rows(partner)).isZero();
    }

    @Test
    void 상한_보이는_저장_100명이면_새_저장은_409이고_정지로_99명이면_204이며_정지를_풀면_101명에서_다시_409다() throws Exception {
        List<User> saved = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            User each = newUser(UserRole.ARTIST, "limit-" + i + "@example.com");
            insertRow(partner, each);
            saved.add(each);
        }
        User newcomer = newUser(UserRole.ARTIST, "newcomer@example.com");

        save(partner, newcomer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SAVED_ARTIST_LIMIT_EXCEEDED"));
        assertThat(rows(partner)).isEqualTo(100);
        save(partner, saved.get(0)).andExpect(status().isNoContent());

        changeStatus(saved.get(0), "SUSPENDED");
        save(partner, newcomer).andExpect(status().isNoContent());

        changeStatus(saved.get(0), "ACTIVE");
        list(partner).andExpect(jsonPath("$.totalElements").value(101));
        save(partner, newUser(UserRole.ARTIST, "late@example.com"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SAVED_ARTIST_LIMIT_EXCEEDED"));
    }

    @Test
    void 대상_없는_사용자_EVENT_PARTNER_정지_탈퇴_아티스트는_모두_같은_404_ARTIST_NOT_FOUND이고_행이_없다() throws Exception {
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        changeStatus(suspended, "SUSPENDED");
        User withdrawn = newUser(UserRole.ARTIST, "withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");

        List<String> bodies = new ArrayList<>();
        for (String target : List.of(
                UUID.randomUUID().toString(),
                otherPartner.getId().toString(),
                suspended.getId().toString(),
                withdrawn.getId().toString())) {
            bodies.add(save(partner, target)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"))
                    .andReturn()
                    .getResponse()
                    .getContentAsString());
        }

        assertThat(bodies).containsOnly(bodies.get(0));
        assertThat(rows(partner)).isZero();
    }
}
