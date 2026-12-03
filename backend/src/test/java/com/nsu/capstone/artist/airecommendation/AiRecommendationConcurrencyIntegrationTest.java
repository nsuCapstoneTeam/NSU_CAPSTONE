package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.logging.LogCapture;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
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

/** API 13 §5의 동시성 결과를 두 개 이상의 실제 DB 연결로 확인한다. 기다리는 문장은 pg_stat_activity로 확인한다. */
class AiRecommendationConcurrencyIntegrationTest extends AiRecommendationIntegrationTestBase {

    private static final long WAIT_SECONDS = 10;

    @Autowired
    DataSource dataSource;

    @Autowired
    Environment environment;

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
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    /** 다른 연결이 잠금을 쥔 채 커밋하지 않는다. 커밋하지 않고 닫으면 롤백해서 잠금을 푼다. */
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
