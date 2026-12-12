package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 탈퇴·정지·운영자 SQL과의 겹침(계약 21 §6.3 표, §10 "저장과 탈퇴 겹침" 등). 두 DB 연결로 순서를 정한다. */
class EvidenceVerificationWishOverlapIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    ExecutorService threads;

    @BeforeEach
    void startThreads() {
        threads = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    void 저장과_탈퇴_탈퇴가_먼저_users_행을_잡으면_저장은_기다린_뒤_403이고_행이_없다() throws Exception {
        Future<Integer> saving;
        try (HeldLock withdrawal = new HeldLock(updateStatus("WITHDRAWN"))) {
            saving = threads.submit(() -> save(artist, "BUSINESS_REGISTRATION")
                    .andReturn()
                    .getResponse()
                    .getStatus());
            awaitLockWait("FOR SHARE");
            withdrawal.commit();
        }

        assertThat(saving.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(403);
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 저장과_탈퇴_저장이_먼저_잡으면_탈퇴는_기다린_뒤_끝나고_행이_없다() throws Exception {
        Future<Integer> withdrawing;
        try (HeldLock saving = holdSavedRow()) {
            withdrawing = threads.submit(() -> jdbcTemplate.update(updateStatus("WITHDRAWN")));
            awaitLockWait("UPDATE users");
            saving.commit();
        }

        assertThat(withdrawing.get(WAIT_SECONDS, TimeUnit.SECONDS)).isOne();
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 저장과_정지_정지가_먼저면_저장은_기다린_뒤_403이고_행이_없다() throws Exception {
        Future<Integer> saving;
        try (HeldLock suspension = new HeldLock(updateStatus("SUSPENDED"))) {
            saving = threads.submit(() -> save(artist, "BUSINESS_REGISTRATION")
                    .andReturn()
                    .getResponse()
                    .getStatus());
            awaitLockWait("FOR SHARE");
            suspension.commit();
        }

        assertThat(saving.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(403);
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 저장과_정지_저장이_먼저면_정지는_기다린_뒤_끝나고_행은_남는다() throws Exception {
        Future<Integer> suspending;
        try (HeldLock saving = holdSavedRow()) {
            suspending = threads.submit(() -> jdbcTemplate.update(updateStatus("SUSPENDED")));
            awaitLockWait("UPDATE users");
            saving.commit();
        }

        assertThat(suspending.get(WAIT_SECONDS, TimeUnit.SECONDS)).isOne();
        assertThat(rows(artist)).isOne();
    }

    @Test
    void 삭제와_탈퇴를_같은_순간에_출발시키면_교착_없이_둘_다_끝나고_행이_없다() throws Exception {
        for (int round = 0; round < 20; round++) {
            User roundArtist = newUser(UserRole.ARTIST, "round-" + round + "@example.com");
            insertRow(roundArtist, "BUSINESS_REGISTRATION");
            insertRow(roundArtist, "PERFORMANCE_PARTICIPATION");
            insertRow(roundArtist, "OFFICIAL_ACTIVITY");
            CyclicBarrier start = new CyclicBarrier(2);

            List<Future<Integer>> results = threads.invokeAll(List.<Callable<Integer>>of(
                    () -> {
                        start.await(WAIT_SECONDS, TimeUnit.SECONDS);
                        return remove(roundArtist, "BUSINESS_REGISTRATION")
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    },
                    () -> {
                        start.await(WAIT_SECONDS, TimeUnit.SECONDS);
                        return jdbcTemplate.update(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", roundArtist.getId());
                    }));

            assertThat(results.get(0).get(WAIT_SECONDS, TimeUnit.SECONDS))
                    .as("%d회차 삭제(탈퇴가 먼저 끝나면 탈퇴한 계정의 토큰이라 401)", round)
                    .isIn(204, 401);
            assertThat(results.get(1).get(WAIT_SECONDS, TimeUnit.SECONDS))
                    .as("%d회차 탈퇴", round)
                    .isOne();
            assertThat(rows(roundArtist)).as("%d회차", round).isZero();
        }
    }

    @Test
    void 운영자_SQL과_탈퇴_탈퇴가_먼저면_INSERT는_기다린_뒤_23514이고_행이_없다() throws Exception {
        Future<Integer> inserting;
        try (HeldLock withdrawal = new HeldLock(updateStatus("WITHDRAWN"))) {
            inserting = threads.submit(() -> {
                insertRow(artist, "BUSINESS_REGISTRATION");
                return 1;
            });
            awaitLockWait("INSERT INTO evidence_verification_wishes");
            withdrawal.commit();
        }

        assertThatThrownBy(() -> inserting.get(WAIT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 운영자_SQL과_탈퇴_INSERT가_먼저면_탈퇴는_기다린_뒤_끝나고_행이_없다() throws Exception {
        Future<Integer> withdrawing;
        try (HeldLock inserting = holdSavedRow()) {
            withdrawing = threads.submit(() -> jdbcTemplate.update(updateStatus("WITHDRAWN")));
            awaitLockWait("UPDATE users");
            inserting.commit();
        }

        assertThat(withdrawing.get(WAIT_SECONDS, TimeUnit.SECONDS)).isOne();
        assertThat(rows(artist)).isZero();
    }

    private String updateStatus(String status) {
        return "UPDATE users SET status = '" + status + "' WHERE id = '" + artist.getId() + "'";
    }

    /** 저장이 users 행을 FOR SHARE로 잡고 INSERT한 채 커밋하지 않은 상태를 SQL로 만든다. */
    private HeldLock holdSavedRow() throws SQLException {
        return new HeldLock(
                "SELECT 1 FROM users WHERE id = '" + artist.getId() + "' FOR SHARE",
                "INSERT INTO evidence_verification_wishes (artist_id, verification_type, wished_at) VALUES ('"
                        + artist.getId() + "', 'BUSINESS_REGISTRATION', now())");
    }
}
