package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 목록 API(계약 18 §2, §10 "목록 API"). */
class SavedArtistListApiIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 역할_토큰이_없으면_401() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    }

    @Test
    void 역할_ARTIST는_403_ACCESS_DENIED() throws Exception {
        list(artist)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void 빈_목록() throws Exception {
        list(partner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
    }

    @Test
    void 정렬_최근에_저장한_순서이고_같은_시각이면_PostgreSQL_uuid_비교로_artistId_내림차순이다() throws Exception {
        // Java UUID.compareTo는 부호 있는 비교라 8000…을 7fff…보다 작게 본다. PostgreSQL은 바이트 순서라 8000…이 크다
        User low = newUserWithId(UserRole.ARTIST, "7fffffff-ffff-7fff-bfff-ffffffffffff", "low@example.com");
        User high = newUserWithId(UserRole.ARTIST, "80000000-0000-7000-8000-000000000000", "high@example.com");
        User latest = newUser(UserRole.ARTIST, "latest@example.com");
        clock.set(Instant.parse("2026-12-10T01:00:00Z"));
        save(partner, low).andExpect(status().isNoContent());
        save(partner, high).andExpect(status().isNoContent());
        clock.set(Instant.parse("2026-12-10T02:00:00Z"));
        save(partner, latest).andExpect(status().isNoContent());

        List<String> sameTime = jdbcTemplate.queryForList(
                "SELECT id::text FROM users WHERE id IN (?, ?) ORDER BY id DESC",
                String.class,
                low.getId(),
                high.getId());

        assertThat(artistIds(list(partner)))
                .containsExactly(latest.getId().toString(), sameTime.get(0), sameTime.get(1))
                .startsWith(latest.getId().toString(), high.getId().toString());
    }

    @Test
    void 다시_저장_나중_시각에_다시_저장해도_savedAt과_순서가_그대로다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other@example.com");
        clock.set(Instant.parse("2026-12-10T01:00:00Z"));
        save(partner, artist).andExpect(status().isNoContent());
        clock.set(Instant.parse("2026-12-10T02:00:00Z"));
        save(partner, other).andExpect(status().isNoContent());
        clock.set(Instant.parse("2026-12-10T03:00:00Z"));

        save(partner, artist).andExpect(status().isNoContent());

        list(partner)
                .andExpect(jsonPath("$.items[0].artistId").value(other.getId().toString()))
                .andExpect(jsonPath("$.items[1].artistId").value(artist.getId().toString()))
                .andExpect(jsonPath("$.items[1].savedAt").value("2026-12-10T10:00:00+09:00"));
    }

    @Test
    void 정지_정지된_아티스트는_목록과_개수에서_빠지고_행은_남으며_풀면_원래_자리로_나온다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other@example.com");
        clock.set(Instant.parse("2026-12-10T01:00:00Z"));
        save(partner, artist).andExpect(status().isNoContent());
        clock.set(Instant.parse("2026-12-10T02:00:00Z"));
        save(partner, other).andExpect(status().isNoContent());

        changeStatus(artist, "SUSPENDED");
        list(partner)
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].artistId").value(other.getId().toString()));
        assertThat(rows(partner)).isEqualTo(2);

        changeStatus(artist, "ACTIVE");
        assertThat(artistIds(list(partner)))
                .containsExactly(other.getId().toString(), artist.getId().toString());
    }

    @Test
    void 본인만_두_EVENT_PARTNER가_각자_저장하면_서로의_목록에_상대의_저장이_없다() throws Exception {
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        User other = newUser(UserRole.ARTIST, "other@example.com");
        save(partner, artist).andExpect(status().isNoContent());
        save(otherPartner, other).andExpect(status().isNoContent());

        assertThat(artistIds(list(partner))).containsExactly(artist.getId().toString());
        assertThat(artistIds(list(otherPartner))).containsExactly(other.getId().toString());
    }

    @Test
    void 페이지_size_1로_끝까지_넘기면_겹치거나_빠지는_항목이_없고_마지막을_넘긴_page는_빈_목록이다() throws Exception {
        List<String> saved = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            User each = newUser(UserRole.ARTIST, "page-" + i + "@example.com");
            insertRow(partner, each);
            saved.add(each.getId().toString());
        }

        List<String> seen = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            seen.addAll(artistIds(list(partner, "page", String.valueOf(page), "size", "1")
                    .andExpect(jsonPath("$.totalPages").value(3))));
        }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(saved);
        list(partner, "page", "3", "size", "1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void 페이지_범위_밖이거나_정수가_아닌_값은_400_VALIDATION_ERROR() throws Exception {
        for (String[] params : List.of(
                new String[] {"page", "-1"}, new String[] {"size", "0"}, new String[] {"size", "101"}, new String[] {
                    "size", "abc"
                })) {
            list(partner, params)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void 캐시_응답의_Cache_Control에_no_store가_있다() throws Exception {
        list(partner).andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    @Test
    void 계정_상태_정지된_EVENT_PARTNER의_유효한_토큰으로_한_목록은_200이다() throws Exception {
        insertRow(partner, artist);
        changeStatus(partner, "SUSPENDED");

        list(partner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    private List<String> artistIds(org.springframework.test.web.servlet.ResultActions response) throws Exception {
        return objectMapper
                .readTree(response.andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("items")
                .valueStream()
                .map(item -> item.get("artistId").asString())
                .toList();
    }
}
