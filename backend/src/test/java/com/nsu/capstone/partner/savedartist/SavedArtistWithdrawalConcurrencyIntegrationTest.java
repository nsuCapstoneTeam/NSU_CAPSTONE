package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 탈퇴끼리(계약 18 §10 "탈퇴끼리", ADR D11-2). PostgreSQL uuid 순서로 A1 &lt; A2, P1 &lt; P2다. */
class SavedArtistWithdrawalConcurrencyIntegrationTest extends SavedArtistIntegrationTestBase {

    User p1;
    User p2;
    User a1;
    User a2;

    @BeforeEach
    void saveCrossedRows() {
        p1 = newUserWithId(UserRole.EVENT_PARTNER, "10000000-0000-7000-8000-000000000001", "p1@example.com");
        p2 = newUserWithId(UserRole.EVENT_PARTNER, "10000000-0000-7000-8000-000000000002", "p2@example.com");
        a1 = newUserWithId(UserRole.ARTIST, "20000000-0000-7000-8000-000000000001", "a1@example.com");
        a2 = newUserWithId(UserRole.ARTIST, "20000000-0000-7000-8000-000000000002", "a2@example.com");
        // 힙 순서가 정렬 순서와 반대가 되게 넣는다. 정렬 잠금이 없으면 탈퇴가 뒤의 행부터 잠근다
        insertRow(p2, a2);
        insertRow(p2, a1);
        insertRow(p1, a2);
        insertRow(p1, a1);
    }

    @Test
    void 탈퇴끼리_뒤의_행을_다른_연결이_쥐면_탈퇴는_앞의_행을_잠근_채_기다린다() throws Exception {
        try (HeldLock holder = new HeldLock(lockRow(p1, a2))) {
            CompletableFuture<HeldLock> withdrawal = withdrawAsync(p1);
            try {
                awaitLockWait("UPDATE users SET status = 'WITHDRAWN'");
                try (HeldLock probe = new HeldLock()) {
                    assertThat(probe.countRows(lockRow(p1, a1) + " SKIP LOCKED"))
                            .as("앞의 행 (P1, A1)은 탈퇴가 잠갔다")
                            .isZero();
                }
                holder.close();
                try (HeldLock finished = withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    finished.commit();
                }
            } finally {
                closeWhenDone(withdrawal);
            }
        }
        assertThat(rows(p1)).isZero();
    }

    @Test
    void 탈퇴끼리_앞의_행을_다른_연결이_쥐면_탈퇴는_뒤의_행을_잠그지_않은_채_기다린다() throws Exception {
        try (HeldLock holder = new HeldLock(lockRow(p1, a1))) {
            CompletableFuture<HeldLock> withdrawal = withdrawAsync(p1);
            try {
                awaitLockWait("UPDATE users SET status = 'WITHDRAWN'");
                try (HeldLock probe = new HeldLock()) {
                    assertThat(probe.countRows(lockRow(p1, a2) + " SKIP LOCKED"))
                            .as("뒤의 행 (P1, A2)는 아직 잠기지 않았다")
                            .isOne();
                }
                holder.close();
                try (HeldLock finished = withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    finished.commit();
                }
            } finally {
                closeWhenDone(withdrawal);
            }
        }
        assertThat(rows(p1)).isZero();
    }

    @Test
    void 탈퇴끼리_네_사용자가_동시에_탈퇴해도_교착_없이_모두_끝나고_행이_없다() throws Exception {
        // 공용 풀은 CPU 수에 따라 스레드가 4개보다 적을 수 있어, 배리어가 모두 모이지 못한다
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (int round = 0; round < 20; round++) {
                List<User> users = round == 0 ? List.of(p1, p2, a1, a2) : crossedUsers(round);
                CyclicBarrier barrier = new CyclicBarrier(users.size());
                List<CompletableFuture<String>> withdrawals = new ArrayList<>();
                for (User user : users) {
                    withdrawals.add(CompletableFuture.supplyAsync(() -> withdrawAfter(barrier, user), pool));
                }
                for (CompletableFuture<String> withdrawal : withdrawals) {
                    assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS))
                            .as("%d회차", round)
                            .isEqualTo("OK");
                }
                for (User user : users) {
                    assertThat(rows(user)).as("%d회차", round).isZero();
                }
            }
        }
    }

    private List<User> crossedUsers(int round) {
        User partnerOne = newUser(UserRole.EVENT_PARTNER, "p1-" + round + "@example.com");
        User partnerTwo = newUser(UserRole.EVENT_PARTNER, "p2-" + round + "@example.com");
        User artistOne = newUser(UserRole.ARTIST, "a1-" + round + "@example.com");
        User artistTwo = newUser(UserRole.ARTIST, "a2-" + round + "@example.com");
        insertRow(partnerTwo, artistTwo);
        insertRow(partnerTwo, artistOne);
        insertRow(partnerOne, artistTwo);
        insertRow(partnerOne, artistOne);
        return List.of(partnerOne, partnerTwo, artistOne, artistTwo);
    }

    private String withdrawAfter(CyclicBarrier barrier, User user) {
        try (HeldLock connection = new HeldLock()) {
            barrier.await(WAIT_SECONDS, TimeUnit.SECONDS);
            connection.execute(withdraw(user));
            connection.commit();
            return "OK";
        } catch (SQLException exception) {
            return exception.getSQLState();
        } catch (Exception exception) {
            return exception.toString();
        }
    }

    private CompletableFuture<HeldLock> withdrawAsync(User user) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new HeldLock(withdraw(user));
            } catch (SQLException exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    /** 단언이 실패해도 탈퇴 연결이 열린 트랜잭션으로 남아 다음 테스트의 정리를 막지 않게 한다. */
    private static void closeWhenDone(CompletableFuture<HeldLock> withdrawal) {
        withdrawal.whenComplete((connection, failure) -> {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException ignored) {
                    // 이미 닫혔거나 끊긴 연결이다
                }
            }
        });
    }

    private static String withdraw(User user) {
        return "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + user.getId() + "'";
    }

    private static String lockRow(User eventPartner, User savedArtist) {
        return "SELECT 1 FROM saved_artists WHERE event_partner_id = '" + eventPartner.getId() + "' AND artist_id = '"
                + savedArtist.getId() + "' FOR UPDATE";
    }
}
