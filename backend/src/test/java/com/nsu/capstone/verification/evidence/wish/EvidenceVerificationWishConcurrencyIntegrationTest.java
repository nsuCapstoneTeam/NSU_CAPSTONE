package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** 동시 저장·삭제(계약 21 §6.2, §6.3 표, §10 "동시 저장"·"저장의 격리 수준"·"겹친 삭제"). */
class EvidenceVerificationWishConcurrencyIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 동시_저장_같은_항목을_동시에_저장하면_둘_다_204이고_행은_하나다() throws Exception {
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                User roundArtist = newUser(UserRole.ARTIST, "artist-" + round + "@example.com");
                CyclicBarrier start = new CyclicBarrier(2);

                for (Future<Integer> status : requests.invokeAll(List.of(
                        saveAfter(start, roundArtist, "BUSINESS_REGISTRATION"),
                        saveAfter(start, roundArtist, "BUSINESS_REGISTRATION")))) {
                    assertThat(status.get(WAIT_SECONDS, TimeUnit.SECONDS))
                            .as("%d회차", round)
                            .isEqualTo(204);
                }
                assertThat(rows(roundArtist)).as("%d회차", round).isOne();
            }
        }
    }

    /**
     * DB 기본 격리 수준이 REPEATABLE READ여도 저장은 READ COMMITTED로 돈다(계약 21 §6.2). 동시에 출발시키는 시험만으로는 DB에서 차례로 돌아
     * 잘못된 격리 수준도 통과할 수 있어서, 다른 연결의 INSERT를 기다리게 한 뒤 커밋한다.
     */
    @Test
    void 저장의_격리_수준_DB_기본이_REPEATABLE_READ여도_기다린_저장은_204이고_행은_하나다() throws Exception {
        useDefaultIsolation("= 'repeatable read'");
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                    .isEqualTo("repeatable read");
            Future<Integer> saving;
            try (HeldLock holder = new HeldLock("INSERT INTO evidence_verification_wishes"
                    + " (artist_id, verification_type, wished_at) VALUES ('" + artist.getId()
                    + "', 'BUSINESS_REGISTRATION', now())")) {
                saving = requests.submit(() -> statusOfSaving(artist, "BUSINESS_REGISTRATION"));
                awaitLockWait("evidence_verification_wishes");
                holder.commit();
            }

            assertThat(saving.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        } finally {
            useDefaultIsolation("TO DEFAULT");
        }

        assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                .isEqualTo("read committed");
        assertThat(rows(artist)).isOne();
    }

    @Test
    void 동시_저장_다른_항목은_서로_기다리지_않는다() throws Exception {
        try (HeldLock holder = new HeldLock("INSERT INTO evidence_verification_wishes"
                        + " (artist_id, verification_type, wished_at) VALUES ('" + artist.getId()
                        + "', 'BUSINESS_REGISTRATION', now())");
                ExecutorService requests = Executors.newSingleThreadExecutor()) {
            Future<Integer> other = requests.submit(() -> statusOfSaving(artist, "OFFICIAL_ACTIVITY"));

            assertThat(other.get(2, TimeUnit.SECONDS)).isEqualTo(204);

            holder.commit();
        }

        assertThat(rows(artist)).isEqualTo(2);
    }

    @Test
    void 겹친_삭제_DB_기본이_REPEATABLE_READ여도_기다린_삭제는_204이고_행이_없다() throws Exception {
        insertRow(artist, "BUSINESS_REGISTRATION");
        useDefaultIsolation("= 'repeatable read'");
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            Future<Integer> removing;
            try (HeldLock holder = new HeldLock("DELETE FROM evidence_verification_wishes WHERE artist_id = '"
                    + artist.getId() + "' AND verification_type = 'BUSINESS_REGISTRATION'")) {
                removing = requests.submit(() -> remove(artist, "BUSINESS_REGISTRATION")
                        .andReturn()
                        .getResponse()
                        .getStatus());
                awaitLockWait("evidence_verification_wishes");
                holder.commit();
            }

            assertThat(removing.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        } finally {
            useDefaultIsolation("TO DEFAULT");
        }

        assertThat(rows(artist)).isZero();
    }

    private int statusOfSaving(User target, String verificationType) throws Exception {
        return save(target, verificationType).andReturn().getResponse().getStatus();
    }

    private Callable<Integer> saveAfter(CyclicBarrier start, User target, String verificationType) {
        return () -> {
            start.await(WAIT_SECONDS, TimeUnit.SECONDS);
            return statusOfSaving(target, verificationType);
        };
    }
}
