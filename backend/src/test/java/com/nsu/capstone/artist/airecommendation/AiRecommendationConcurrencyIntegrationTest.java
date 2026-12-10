package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.logging.LogCapture;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** API 13 §5의 동시성 결과를 두 개 이상의 실제 DB 연결로 확인한다. 기다리는 문장은 pg_stat_activity로 확인한다. */
class AiRecommendationConcurrencyIntegrationTest extends AiRecommendationIntegrationTestBase {

    private static final long WAIT_SECONDS = 10;

    @Autowired
    DataSource dataSource;

    @Autowired
    Environment environment;

    @Autowired
    AiConsentLocks consentLocks;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    /** 스레드가 끝난 뒤에 부모 클래스의 정리(@AfterEach)가 돌게 한다. */
    @AfterEach
    void stopThreads() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void aTurnOnThatCannotLockTheAccountInThreeSecondsIsBusyAndWritesNothing() throws Exception {
        try (LogCapture capture = LogCapture.start(environment);
                HeldLock lock = new HeldLock(updateAccount("status = status"))) {
            Future<ResultActions> put = executor.submit(() -> turnOn(artist, "v1", 0));
            awaitLockWait("FOR SHARE");

            assertThat(put).succeedsWithin(Duration.ofSeconds(WAIT_SECONDS));
            assertBusy(put.get());
            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("AiRecommendationSettings"))
                    .singleElement()
                    .satisfies(line -> assertThat(line)
                            .contains("\"level\":\"WARN\"")
                            .contains(artist.getId().toString()));
        }

        assertThat(consentRows(artist)).isZero();
        assertThat(revisionRows(artist)).isZero();
    }

    @Test
    void aTurnOffThatCannotLockTheAccountInThreeSecondsIsBusyAndWritesNothing() throws Exception {
        try (HeldLock lock = new HeldLock(updateAccount("status = status"))) {
            Future<ResultActions> delete = executor.submit(() -> turnOff(artist));
            awaitLockWait("FOR SHARE");

            assertThat(delete).succeedsWithin(Duration.ofSeconds(WAIT_SECONDS));
            assertBusy(delete.get());
        }

        assertThat(revisionRows(artist)).isZero();
    }

    @Test
    void aTurnOnWaitingOnAWithdrawalIsRefusedAfterItCommits() throws Exception {
        try (HeldLock withdrawal = new HeldLock(updateAccount("status = 'WITHDRAWN'"))) {
            Future<ResultActions> put = executor.submit(() -> turnOn(artist, "v1", 0));
            awaitLockWait("FOR SHARE");

            withdrawal.commit();

            put.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }

        assertThat(consentRows(artist)).isZero();
    }

    /** 탈퇴는 unique 칸(email)까지 바꾼다. 첫 끄기가 users 행보다 revision 행을 먼저 만들면 교착이나 남는 행이 생긴다. */
    @Test
    void aFirstTurnOffWaitingOnAWithdrawalWritesNothing() throws Exception {
        try (HeldLock withdrawal = new HeldLock(withdrawArtist())) {
            Future<ResultActions> delete = executor.submit(() -> turnOff(artist));
            awaitLockWait("FOR SHARE");

            withdrawal.commit();

            delete.get(WAIT_SECONDS, TimeUnit.SECONDS).andExpect(status().isNoContent());
        }

        assertThat(revisionRows(artist)).isZero();
    }

    @Test
    void aWithdrawalWaitingOnAFirstTurnOffFinishesWithoutDeadlock() throws Exception {
        try (HeldLock setting = new HeldLock(lockSetting())) {
            Future<ResultActions> delete = executor.submit(() -> turnOff(artist));
            awaitLockWait("pg_advisory_xact_lock");
            Future<Integer> withdrawal = executor.submit(() -> jdbcTemplate.update(withdrawArtist()));
            awaitLockWait("WITHDRAWN");

            setting.commit();

            delete.get(WAIT_SECONDS, TimeUnit.SECONDS).andExpect(status().isNoContent());
            assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
        }
    }

    @Test
    void twoFirstTurnOnsLeaveOneConsent() throws Exception {
        try (HeldLock setting = new HeldLock(lockSetting())) {
            Future<ResultActions> first = executor.submit(() -> turnOn(artist, "v1", 0));
            Future<ResultActions> second = executor.submit(() -> turnOn(artist, "v1", 0));
            awaitLockWaits("pg_advisory_xact_lock", 2);

            setting.commit();

            first.get(WAIT_SECONDS, TimeUnit.SECONDS).andExpect(status().isOk());
            second.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(1));
        }

        assertThat(consentRows(artist)).isEqualTo(1);
    }

    @Test
    void aTurnOffQueuedBehindATurnOnLeavesTheSettingOff() throws Exception {
        try (HeldLock setting = new HeldLock(lockSetting())) {
            Future<ResultActions> put = executor.submit(() -> turnOn(artist, "v1", 0));
            awaitLockWaits("pg_advisory_xact_lock", 1);
            Future<ResultActions> delete = executor.submit(() -> turnOff(artist));
            awaitLockWaits("pg_advisory_xact_lock", 2);

            setting.commit();

            put.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.isTurnedOn").value(true));
            delete.get(WAIT_SECONDS, TimeUnit.SECONDS).andExpect(status().isNoContent());
        }

        getSetting(artist).andExpect(content().json("""
                {"isTurnedOn": false, "revision": 2}
                """));
        assertThat(consentRows(artist)).isEqualTo(1);
    }

    /** 꺼진 상태에서 늦게 도착한 켜기가 그 사이의 끄기를 뒤집지 않는다. */
    @Test
    void aTurnOnQueuedBehindATurnOffIsRefusedAsStale() throws Exception {
        try (HeldLock setting = new HeldLock(lockSetting())) {
            Future<ResultActions> delete = executor.submit(() -> turnOff(artist));
            awaitLockWaits("pg_advisory_xact_lock", 1);
            Future<ResultActions> put = executor.submit(() -> turnOn(artist, "v1", 0));
            awaitLockWaits("pg_advisory_xact_lock", 2);

            setting.commit();

            delete.get(WAIT_SECONDS, TimeUnit.SECONDS).andExpect(status().isNoContent());
            put.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("AI_RECOMMENDATION_STATE_CHANGED"));
        }

        assertThat(consentRows(artist)).isZero();
    }

    /** 재생 주소 발급(ADR recommendation_generation/03 D8)이 곡을 다시 판정하는 동안 끄기는 기다린다. */
    @Test
    void aTurnOffWaitsUntilATransactionHoldingTheReadLockEnds() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Future<?> reader = holdReadLock(release);
        Future<ResultActions> delete = executor.submit(() -> turnOff(artist));
        awaitLockWait("pg_advisory_xact_lock(");

        release.countDown();

        reader.get(WAIT_SECONDS, TimeUnit.SECONDS);
        delete.get(WAIT_SECONDS, TimeUnit.SECONDS).andExpect(status().isNoContent());
    }

    /** 탈퇴가 계정 행을 바꾸는 중에 곡을 다시 판정하지 않게, 읽는 트랜잭션이 끝날 때까지 탈퇴가 기다린다. */
    @Test
    void aWithdrawalWaitsUntilATransactionHoldingTheReadLockEnds() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Future<?> reader = holdReadLock(release);
        Future<Integer> withdrawal = executor.submit(() -> jdbcTemplate.update(withdrawArtist()));
        awaitLockWait("WITHDRAWN");

        release.countDown();

        reader.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
    }

    @Test
    void twoTransactionsReadingTheSameArtistDoNotWaitForEachOther() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Future<?> first = holdReadLock(release);
        Future<?> second = holdReadLock(release);

        release.countDown();

        first.get(WAIT_SECONDS, TimeUnit.SECONDS);
        second.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    /** 끄기와 같은 순서(계정 → 동의 키)가 아니면 계정을 먼저 잠근 쪽과 교착할 수 있다. */
    @Test
    void theReadLockDoesNotTakeTheConsentKeyWhileItWaitsForTheAccount() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (HeldLock account = new HeldLock(updateAccount("status = status"))) {
            Future<?> reader = startReader(new CountDownLatch(1), release);
            awaitLockWait("FOR SHARE");

            assertThat(jdbcTemplate.queryForObject(
                            lockSetting().replace("pg_advisory_xact_lock", "pg_try_advisory_xact_lock"), Boolean.class))
                    .isTrue();

            account.commit();
            release.countDown();
            reader.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    @Test
    void theReadLockIsRefusedOutsideATransaction() {
        assertThatThrownBy(() -> consentLocks.lockForRead(artist.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /** release를 셀 때까지 lockForRead를 부른 트랜잭션을 열어 둔다. pg_stat_activity를 보는 쪽은 트랜잭션 밖이어야 한다. */
    private Future<?> holdReadLock(CountDownLatch release) throws InterruptedException {
        CountDownLatch locked = new CountDownLatch(1);
        Future<?> reader = startReader(locked, release);
        assertThat(locked.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        return reader;
    }

    private Future<?> startReader(CountDownLatch locked, CountDownLatch release) {
        return executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            consentLocks.lockForRead(artist.getId());
            locked.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }));
    }

    private String lockSetting() {
        return "SELECT pg_advisory_xact_lock(hashtextextended('ai_analysis_consent:' || '" + artist.getId()
                + "'::uuid, 0))";
    }

    private String withdrawArtist() {
        return updateAccount("status = 'WITHDRAWN', email = 'withdrawn@example.invalid'");
    }

    private String updateAccount(String assignment) {
        return "UPDATE users SET " + assignment + " WHERE id = '" + artist.getId() + "'";
    }

    private static void assertBusy(ResultActions response) throws Exception {
        response.andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_RECOMMENDATION_BUSY"))
                .andExpect(header().doesNotExist("Retry-After"));
    }

    /** 이 문장 조각을 가진 연결이 잠금을 기다리는 상태가 될 때까지 기다린다. 잠깐 자는 것으로 순서를 가정하지 않는다. */
    private void awaitLockWait(String queryFragment) throws InterruptedException {
        awaitLockWaits(queryFragment, 1);
    }

    private void awaitLockWaits(String queryFragment, int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting >= count) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    /** commit 전까지 다른 연결이 잠금을 쥔다. 커밋하지 않고 닫으면 롤백해서 잠금을 푼다. */
    private final class HeldLock implements AutoCloseable {

        private final Connection connection;

        HeldLock(String lockSql) throws SQLException {
            connection = dataSource.getConnection();
            try {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    statement.execute(lockSql);
                }
            } catch (SQLException | RuntimeException exception) {
                connection.close();
                throw exception;
            }
        }

        void commit() throws SQLException {
            connection.commit();
        }

        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }
}
