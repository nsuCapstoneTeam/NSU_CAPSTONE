package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * 앱을 거치지 않는 운영자 SQL과 탈퇴의 겹침(계약 18 §10 "운영자 SQL과 탈퇴 겹침", "운영자 삭제와 탈퇴 겹침", ADR "넘기는 것" 운영 절차).
 */
class SavedArtistOperatorSqlIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 운영자_SQL과_탈퇴_겹침_탈퇴를_보류한_채_INSERT하면_기다리고_탈퇴_커밋_뒤_거절된다() throws Exception {
        CompletableFuture<String> insert;
        try (HeldLock withdrawal = new HeldLock(withdraw(partner))) {
            insert = CompletableFuture.supplyAsync(() -> run(insertSql(partner, artist)));
            awaitLockWait("INSERT INTO saved_artists");
            withdrawal.commit();
        }

        assertThat(insert.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo("23514");
        assertThat(rows(partner)).isZero();
    }

    @Test
    void 운영자_SQL과_탈퇴_겹침_INSERT를_보류한_채_탈퇴하면_기다리고_INSERT_커밋_뒤_탈퇴가_지운다() throws Exception {
        CompletableFuture<String> withdrawal;
        try (HeldLock insert = new HeldLock(insertSql(partner, artist))) {
            withdrawal = CompletableFuture.supplyAsync(() -> run(withdraw(partner)));
            awaitLockWait("UPDATE users SET status = 'WITHDRAWN'");
            insert.commit();
        }

        assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo("OK");
        assertThat(rows(partner)).isZero();
    }

    @Test
    void 운영자_삭제와_탈퇴_겹침_동시에_출발해도_교착_없이_둘_다_끝나고_행이_없다() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                User eventPartner = newUser(UserRole.EVENT_PARTNER, "partner-" + round + "@example.com");
                for (int i = 0; i < 3; i++) {
                    insertRow(eventPartner, newUser(UserRole.ARTIST, "artist-" + round + "-" + i + "@example.com"));
                }
                CyclicBarrier barrier = new CyclicBarrier(2);
                CompletableFuture<String> operator =
                        CompletableFuture.supplyAsync(() -> runAfter(barrier, operatorDelete(eventPartner)), pool);
                CompletableFuture<String> withdrawal =
                        CompletableFuture.supplyAsync(() -> runAfter(barrier, withdraw(eventPartner)), pool);

                assertThat(operator.get(WAIT_SECONDS, TimeUnit.SECONDS))
                        .as("%d회차 운영 SQL", round)
                        .isEqualTo("OK");
                assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS))
                        .as("%d회차 탈퇴", round)
                        .isEqualTo("OK");
                assertThat(rows(eventPartner)).as("%d회차", round).isZero();
            }
        }
    }

    @Test
    void 운영자_삭제와_탈퇴_겹침_운영_SQL이_B를_기다리는_사이_A가_저장되고_탈퇴가_겹쳐도_교착이_없다() throws Exception {
        User b = newUserWithId(UserRole.ARTIST, "20000000-0000-7000-8000-00000000000b", "b@example.com");
        User a = newUserWithId(UserRole.ARTIST, "20000000-0000-7000-8000-00000000000a", "a@example.com");
        insertRow(partner, b);

        CompletableFuture<String> operator;
        CompletableFuture<String> withdrawal;
        try (HeldLock rowB = new HeldLock(lockRow(partner, b))) {
            operator = CompletableFuture.supplyAsync(() -> run(operatorDelete(partner)));
            awaitLockWait("WITH locked AS");
            insertRow(partner, a);
            withdrawal = CompletableFuture.supplyAsync(() -> run(withdraw(partner)));
            awaitLockWait("UPDATE users SET status = 'WITHDRAWN'");
            try (HeldLock probe = new HeldLock()) {
                assertThat(probe.countRows(lockRow(partner, a) + " SKIP LOCKED"))
                        .as("탈퇴가 앞의 A를 잠그고 B를 기다린다")
                        .isZero();
            }
        }

        assertThat(operator.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo("OK");
        assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo("OK");
        assertThat(rows(partner)).isZero();
    }

    /** ADR "넘기는 것"의 운영 절차 한 문장. 정렬 순서로 잠근 키만 지운다. */
    static String operatorDelete(User eventPartner) {
        return "WITH locked AS (SELECT event_partner_id, artist_id FROM saved_artists WHERE event_partner_id = '"
                + eventPartner.getId() + "' ORDER BY event_partner_id, artist_id FOR UPDATE)"
                + " DELETE FROM saved_artists s USING locked l"
                + " WHERE s.event_partner_id = l.event_partner_id AND s.artist_id = l.artist_id";
    }

    private static String insertSql(User eventPartner, User savedArtist) {
        return "INSERT INTO saved_artists (event_partner_id, artist_id, saved_at) VALUES ('" + eventPartner.getId()
                + "', '" + savedArtist.getId() + "', now())";
    }

    private static String withdraw(User user) {
        return "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + user.getId() + "'";
    }

    private static String lockRow(User eventPartner, User savedArtist) {
        return "SELECT 1 FROM saved_artists WHERE event_partner_id = '" + eventPartner.getId() + "' AND artist_id = '"
                + savedArtist.getId() + "' FOR UPDATE";
    }

    /** 문장을 실행하고 커밋한다. 성공이면 "OK", DB 오류면 그 SQLState다. */
    private String run(String sql) {
        try (HeldLock connection = new HeldLock()) {
            connection.execute(sql);
            connection.commit();
            return "OK";
        } catch (SQLException exception) {
            return exception.getSQLState();
        }
    }

    private String runAfter(CyclicBarrier barrier, String sql) {
        try {
            barrier.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception exception) {
            return exception.toString();
        }
        return run(sql);
    }
}
