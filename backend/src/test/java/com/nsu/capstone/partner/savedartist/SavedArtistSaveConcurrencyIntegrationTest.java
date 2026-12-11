package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

/** 동시 저장(계약 18 §10 "동시 저장(상한)", "동시 저장(같은 쌍)", §6.3 표). 회차마다 새 EVENT_PARTNER로 요청 한도를 피한다. */
class SavedArtistSaveConcurrencyIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 동시_저장_상한_보이는_99명에서_다른_두_명을_동시에_저장하면_하나는_204_하나는_409이고_100명이다() throws Exception {
        List<User> saved = new ArrayList<>();
        for (int i = 0; i < 99; i++) {
            saved.add(newUser(UserRole.ARTIST, "saved-" + i + "@example.com"));
        }
        User first = newUser(UserRole.ARTIST, "first@example.com");
        User second = newUser(UserRole.ARTIST, "second@example.com");

        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                User eventPartner = newUser(UserRole.EVENT_PARTNER, "partner-" + round + "@example.com");
                for (User each : saved) {
                    insertRow(eventPartner, each);
                }
                CyclicBarrier start = new CyclicBarrier(2);

                List<Integer> statuses = new ArrayList<>();
                for (Future<Integer> status : requests.invokeAll(
                        List.of(saveAfter(start, eventPartner, first), saveAfter(start, eventPartner, second)))) {
                    statuses.add(status.get(WAIT_SECONDS, TimeUnit.SECONDS));
                }

                assertThat(statuses).as("%d회차", round).containsExactlyInAnyOrder(204, 409);
                assertThat(rows(eventPartner)).as("%d회차", round).isEqualTo(100);
            }
        }
    }

    /**
     * DB 기본 격리 수준이 REPEATABLE READ여도 저장은 READ COMMITTED로 돈다(계약 18 §6.2). 두 저장이 모두 EVENT_PARTNER 잠금을 기다리기 시작한
     * 뒤에 풀어, 둘 다 잠금 전에 스냅숏을 잡게 한다.
     */
    @Test
    void 동시_저장_상한_DB_기본_격리_수준이_REPEATABLE_READ여도_하나는_204_하나는_409이고_100명이다() throws Exception {
        User eventPartner = newUser(UserRole.EVENT_PARTNER, "rr-partner@example.com");
        for (int i = 0; i < 99; i++) {
            insertRow(eventPartner, newUser(UserRole.ARTIST, "saved-" + i + "@example.com"));
        }
        User first = newUser(UserRole.ARTIST, "first@example.com");
        User second = newUser(UserRole.ARTIST, "second@example.com");

        List<Integer> statuses = new ArrayList<>();
        useDefaultIsolation("= 'repeatable read'");
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                    .isEqualTo("repeatable read");
            List<Future<Integer>> saves;
            try (HeldLock lock = new HeldLock("SELECT pg_advisory_xact_lock(hashtextextended('saved_artists:' || '"
                    + eventPartner.getId() + "'::uuid, 0))")) {
                saves = List.of(
                        requests.submit(() -> statusOfSaving(eventPartner, first)),
                        requests.submit(() -> statusOfSaving(eventPartner, second)));
                awaitWaitingAdvisoryLocks(2);
            }
            for (Future<Integer> save : saves) {
                statuses.add(save.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        } finally {
            useDefaultIsolation("TO DEFAULT");
        }
        assertThat(jdbcTemplate.queryForObject("SHOW default_transaction_isolation", String.class))
                .isEqualTo("read committed");

        assertThat(statuses).containsExactlyInAnyOrder(204, 409);
        assertThat(rows(eventPartner)).isEqualTo(100);
    }

    @Test
    void 동시_저장_같은_쌍_같은_아티스트를_동시에_저장하면_둘_다_204이고_행은_하나다() throws Exception {
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                User eventPartner = newUser(UserRole.EVENT_PARTNER, "partner-" + round + "@example.com");
                CyclicBarrier start = new CyclicBarrier(2);

                for (Future<Integer> status : requests.invokeAll(
                        List.of(saveAfter(start, eventPartner, artist), saveAfter(start, eventPartner, artist)))) {
                    assertThat(status.get(WAIT_SECONDS, TimeUnit.SECONDS))
                            .as("%d회차", round)
                            .isEqualTo(204);
                }
                assertThat(rows(eventPartner)).as("%d회차", round).isOne();
            }
        }
    }

    private int statusOfSaving(User eventPartner, User target) throws Exception {
        return save(eventPartner, target).andReturn().getResponse().getStatus();
    }

    /**
     * 이 DB의 기본 격리 수준을 바꾸고, 풀의 연결을 새로 열게 한다.
     *
     * <p>연결을 모두 빌린 뒤에 비운다. 바로 비우면 바꾸기 전 설정으로 만들던 연결이 비운 뒤에 풀에 들어와 남아, 다음 테스트가 바뀐 격리 수준을 물려받는다.
     */
    private void useDefaultIsolation(String setting) throws SQLException {
        String database = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        jdbcTemplate.execute("ALTER DATABASE \"" + database + "\" SET default_transaction_isolation " + setting);
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        List<Connection> borrowed = new ArrayList<>();
        try {
            while (borrowed.size() < pool.getMaximumPoolSize()) {
                borrowed.add(pool.getConnection());
            }
            pool.getHikariPoolMXBean().softEvictConnections();
        } finally {
            for (Connection connection : borrowed) {
                connection.close();
            }
        }
    }

    private void awaitWaitingAdvisoryLocks(int expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        int waiting = 0;
        while (waiting < expected && System.nanoTime() < deadline) {
            waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Integer.class);
            // 다 모이면 바로 돌아간다. 더 쉬면 먼저 기다린 저장의 lock_timeout(3초)이 지날 수 있다.
            if (waiting < expected) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
        }
        assertThat(waiting).isEqualTo(expected);
    }

    private Callable<Integer> saveAfter(CyclicBarrier start, User eventPartner, User target) {
        return () -> {
            start.await(WAIT_SECONDS, TimeUnit.SECONDS);
            return save(eventPartner, target).andReturn().getResponse().getStatus();
        };
    }
}
