package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;

/** 탈퇴와 쓰기를 두 커밋 순서로 겹친다(ADR authentication/02 D3). */
public abstract class WithdrawalOverlapTestBase extends AccountWithdrawalIntegrationTestBase {

    private static final long WAIT_SECONDS = 10;

    @Autowired
    protected DataSource dataSource;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @AfterEach
    void stopThreads() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    /** 탈퇴가 먼저: 탈퇴가 커밋하기 전에 시작한 쓰기는 기다렸다가 거절되어야 한다. 쓰기의 결과(예외 포함)를 돌려준다. */
    protected <T> Future<T> writeDuringWithdrawal(User user, Callable<T> write) throws Exception {
        try (Connection withdrawal = dataSource.getConnection();
                Statement statement = withdrawal.createStatement()) {
            withdrawal.setAutoCommit(false);
            try {
                statement.execute("SELECT withdraw_account('" + user.getId() + "'::uuid)");
                Future<T> result = executor.submit(write);
                awaitLockWaiters(1, result);
                withdrawal.commit();
                awaitDone(result);
                return result;
            } finally {
                withdrawal.rollback();
                withdrawal.setAutoCommit(true);
            }
        }
    }

    /**
     * 쓰기가 먼저: 쓰기가 계정 행을 잠근 뒤 {@code blockedTable}에 쓰려다 멈춘 사이에 탈퇴를 시작한다. 탈퇴는 쓰기의 커밋을 기다린 뒤 그
     * 결과를 지워야 한다.
     */
    protected <T> T withdrawalDuringWrite(User user, String blockedTable, Callable<T> write) throws Exception {
        try (Connection blocker = dataSource.getConnection();
                Statement statement = blocker.createStatement()) {
            blocker.setAutoCommit(false);
            try {
                statement.execute("LOCK TABLE " + blockedTable + " IN SHARE MODE");
                Future<T> written = executor.submit(write);
                awaitLockWaiters(1, written);
                Future<String> withdrawal = executor.submit(() -> withdraw(user.getId()));
                awaitLockWaiters(2, withdrawal);
                blocker.commit();
                T result = written.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo("WITHDRAWN");
                return result;
            } finally {
                blocker.rollback();
                blocker.setAutoCommit(true);
            }
        }
    }

    private void awaitLockWaiters(int expected, Future<?> latest) throws SQLException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(WAIT_SECONDS).toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                    """, Integer.class);
            if (waiting != null && waiting >= expected) {
                return;
            }
            assertThat(latest.isDone()).as("잠금을 기다리지 않고 끝났다").isFalse();
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 연결이 " + expected + "개가 되지 않았다");
    }

    private static void awaitDone(Future<?> future) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(WAIT_SECONDS).toNanos();
        while (!future.isDone() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(future.isDone()).as("탈퇴 커밋 뒤 쓰기가 끝난다").isTrue();
    }
}
