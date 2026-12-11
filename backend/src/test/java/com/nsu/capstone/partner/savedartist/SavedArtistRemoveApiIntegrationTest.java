package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** 해제 API(계약 18 §4, §10 "해제 API"). */
class SavedArtistRemoveApiIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 해제_저장한_뒤_해제하면_204이고_목록에서_빠진다() throws Exception {
        insertRow(partner, artist);

        remove(partner, artist).andExpect(status().isNoContent());

        assertThat(rows(partner)).isZero();
        list(partner).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void 해제_저장하지_않은_아티스트_없는_사용자_정지된_아티스트도_204다() throws Exception {
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        changeStatus(suspended, "SUSPENDED");

        remove(partner, artist).andExpect(status().isNoContent());
        remove(partner, UUID.randomUUID().toString()).andExpect(status().isNoContent());
        remove(partner, suspended).andExpect(status().isNoContent());
    }

    @Test
    void 역할_토큰이_없으면_401이고_ARTIST는_403_ACCESS_DENIED() throws Exception {
        insertRow(partner, artist);

        mockMvc.perform(delete(PATH + "/" + artist.getId())).andExpect(status().isUnauthorized());
        remove(artist, artist)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(rows(partner)).isOne();
    }

    @Test
    void 숨은_행_정지된_아티스트의_숨은_저장을_해제하면_정지를_풀어도_목록에_나오지_않는다() throws Exception {
        insertRow(partner, artist);
        changeStatus(artist, "SUSPENDED");

        remove(partner, artist).andExpect(status().isNoContent());
        changeStatus(artist, "ACTIVE");

        assertThat(rows(partner)).isZero();
        list(partner).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void 숨은_행_운영_절차_SQL로_지운_뒤에도_정지를_풀면_목록에_나오지_않는다() throws Exception {
        insertRow(partner, artist);
        changeStatus(artist, "SUSPENDED");

        jdbcTemplate.update(SavedArtistOperatorSqlIntegrationTest.operatorDelete(partner));
        changeStatus(artist, "ACTIVE");

        assertThat(rows(partner)).isZero();
        list(partner).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void 계정_상태_SUSPENDED_EVENT_PARTNER의_해제는_204이고_행이_지워진다() throws Exception {
        insertRow(partner, artist);
        changeStatus(partner, "SUSPENDED");

        remove(partner, artist).andExpect(status().isNoContent());

        assertThat(rows(partner)).isZero();
    }

    @Test
    void 본인만_한_EVENT_PARTNER의_해제가_다른_EVENT_PARTNER의_같은_아티스트_저장을_지우지_않는다() throws Exception {
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        insertRow(partner, artist);
        insertRow(otherPartner, artist);

        remove(partner, artist).andExpect(status().isNoContent());

        assertThat(rows(otherPartner)).isOne();
        list(otherPartner).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void 형식_1_2_3_4_5는_400_INVALID_ARTIST_ID() throws Exception {
        remove(partner, "1-2-3-4-5")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARTIST_ID"));
    }

    @Test
    void 잠금_대기_다른_연결이_저장_행을_쥐면_해제는_503_SAVED_ARTIST_BUSY이고_행이_남는다() throws Exception {
        insertRow(partner, artist);

        try (HeldLock holder = new HeldLock("SELECT 1 FROM saved_artists WHERE event_partner_id = '" + partner.getId()
                + "' AND artist_id = '" + artist.getId() + "' FOR UPDATE")) {
            remove(partner, artist)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("SAVED_ARTIST_BUSY"))
                    .andExpect(header().doesNotExist("Retry-After"));
        }
        assertThat(rows(partner)).isOne();
    }

    /**
     * DB 기본 격리 수준이 REPEATABLE READ여도 해제는 READ COMMITTED로 돈다(계약 18 §6.2). 다른 연결이 같은 행을 지우고 커밋하기 전에 해제가 그
     * 행을 기다리게 한다.
     */
    @Test
    void 겹친_해제_DB_기본_격리_수준이_REPEATABLE_READ여도_다른_연결이_먼저_지우고_커밋하면_204이고_행이_없다() throws Exception {
        insertRow(partner, artist);

        int status;
        useDefaultIsolation("= 'repeatable read'");
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                    .isEqualTo("repeatable read");
            Future<Integer> removal;
            try (HeldLock holder = new HeldLock("DELETE FROM saved_artists WHERE event_partner_id = '" + partner.getId()
                    + "' AND artist_id = '" + artist.getId() + "'")) {
                removal = requests.submit(
                        () -> remove(partner, artist).andReturn().getResponse().getStatus());
                awaitLockWait("artist_id = $2");
                holder.commit();
            }
            status = removal.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            useDefaultIsolation("TO DEFAULT");
        }
        assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                .isEqualTo("read committed");

        assertThat(status).isEqualTo(204);
        assertThat(rows(partner)).isZero();
    }
}
