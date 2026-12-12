package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17 §9 "지운 링크 기록"의 트랜잭션 수명. 두 기록 표에 쓰는 트랜잭션과 링크 추가 트랜잭션은 DB 함수
 * {@code performance_video_links_bound_transaction}이 수명을 묶는다(ADR external_links/01 15번).
 */
class PerformanceVideoLinkTransactionBoundIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String INVALID_TRANSACTION_STATE = "25000";
    private static final String TRANSACTION_TIMEOUT = "25P04";

    private static final String INSERT_DELETION =
            "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                    + " VALUES (gen_random_uuid(), '%s', now())";
    private static final String INSERT_TAKEDOWN = "INSERT INTO performance_video_link_takedowns"
            + " (platform, video_id, recorded_at) VALUES ('YOUTUBE', 'AAAAAAAAA01', now())";
    private static final String INSERT_LINK = "INSERT INTO performance_video_links"
            + " (id, artist_id, platform, video_id, title, created_at)"
            + " VALUES (gen_random_uuid(), '%s', 'YOUTUBE', '" + YOUTUBE_ID + "', '영상', now())";

    @Autowired
    DataSource dataSource;

    @Autowired
    PerformanceVideoLinkRepository repository;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void 시작한_지_max_age가_지난_트랜잭션에서_함수를_부르면_거절한다() {
        String state = runInTransaction(statement -> {
            statement.execute("SELECT pg_sleep(0.3)");
            statement.execute("SELECT performance_video_links_bound_transaction(interval '100 milliseconds')");
        });

        assertThat(state).isEqualTo(INVALID_TRANSACTION_STATE);
    }

    @Test
    void 함수가_건_수명이_지나면_DB가_연결을_끊고_그_트랜잭션의_쓰기는_남지_않는다() {
        String state = runInTransaction(statement -> {
            statement.execute("SELECT performance_video_links_bound_transaction(interval '1 second')");
            statement.execute("INSERT INTO performance_video_link_takedowns (platform, video_id, recorded_at)"
                    + " VALUES ('YOUTUBE', 'AAAAAAAAA01', now())");
            statement.execute("SELECT pg_sleep(2)");
        });

        assertThat(state).as("transaction_timeout으로 끊긴 연결의 SQLState").isEqualTo(TRANSACTION_TIMEOUT);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("끊긴 트랜잭션의 쓰기")
                .isZero();
    }

    @Test
    void 이미_긴_타이머가_돌고_있어도_함수가_건_수명은_함수를_부른_때부터_다시_돈다() {
        String state = runInTransaction(statement -> {
            statement.execute("SET LOCAL transaction_timeout = '1h'");
            statement.execute("SELECT pg_sleep(1)");
            statement.execute("SELECT performance_video_links_bound_transaction(interval '2 seconds')");
            // 트랜잭션을 시작한 지 2.5초다. 시작부터 2초로 걸렸다면 여기서 끊긴다.
            statement.execute("SELECT pg_sleep(1.5)");
        });

        assertThat(state).isEqualTo("OK");
    }

    @Test
    void 지운_링크_기록을_쓰면_그_트랜잭션의_남은_수명은_1시간_이하다() {
        AtomicLong seconds = new AtomicLong();

        String state = runInTransaction(statement -> {
            statement.execute("INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)" + " VALUES ('"
                    + UUID.randomUUID() + "', '" + artist.getId() + "', now())");
            seconds.set(timeoutSeconds(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(seconds.get()).as("transaction_timeout(초)").isPositive().isLessThanOrEqualTo(3600);
    }

    @Test
    void 신고_처리_기록을_쓰면_그_트랜잭션의_남은_수명은_1시간_이하다() {
        AtomicLong seconds = new AtomicLong();

        String state = runInTransaction(statement -> {
            statement.execute("INSERT INTO performance_video_link_takedowns (platform, video_id, recorded_at)"
                    + " VALUES ('YOUTUBE', 'AAAAAAAAA01', now())");
            seconds.set(timeoutSeconds(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(seconds.get()).as("transaction_timeout(초)").isPositive().isLessThanOrEqualTo(3600);
    }

    @Test
    void 링크를_추가하면_그_트랜잭션의_남은_수명은_1분_이하다() {
        AtomicLong seconds = new AtomicLong();

        String state = runInTransaction(statement -> {
            statement.execute(
                    "INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)"
                            + " VALUES ('" + UUID.randomUUID() + "', '" + artist.getId() + "', 'YOUTUBE', '"
                            + YOUTUBE_ID
                            + "', '영상', now())");
            seconds.set(timeoutSeconds(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(seconds.get()).as("transaction_timeout(초)").isPositive().isLessThanOrEqualTo(60);
    }

    @Test
    void 링크를_지우는_행_트리거의_기록도_수명이_1시간_이하다() {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");
        AtomicLong seconds = new AtomicLong();

        String state = runInTransaction(statement -> {
            statement.execute("DELETE FROM performance_video_links WHERE id = '" + link + "'");
            seconds.set(timeoutSeconds(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(seconds.get()).as("transaction_timeout(초)").isPositive().isLessThanOrEqualTo(3600);
    }

    @Test
    void 앱의_0행_삭제_기록도_수명이_1시간_이하다() {
        AtomicLong seconds = new AtomicLong();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            repository.delete(artist.getId(), UUID.randomUUID());
            seconds.set(jdbcTemplate.queryForObject(
                    "SELECT extract(epoch FROM current_setting('transaction_timeout')::interval)::bigint", Long.class));
        });

        assertThat(seconds.get()).as("transaction_timeout(초)").isPositive().isLessThanOrEqualTo(3600);
    }

    @Test
    void runbook_신고_처리_SQL도_수명이_1시간_이하다() {
        AtomicLong seconds = new AtomicLong();

        String state = runInTransaction(statement -> {
            statement.execute(PerformanceVideoLinkTakedownRunbookTest.takedownSql("YOUTUBE", YOUTUBE_ID, "")
                    .replace("COMMIT;", ""));
            seconds.set(timeoutSeconds(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(seconds.get()).as("transaction_timeout(초)").isPositive().isLessThanOrEqualTo(3600);
    }

    @Test
    void 이미_더_짧게_걸린_수명은_기록_쓰기와_링크_추가_뒤에도_늘지_않는다() {
        java.util.List<Long> limits = new java.util.ArrayList<>();

        String state = runInTransaction(statement -> {
            statement.execute("SET LOCAL transaction_timeout = '10s'");
            statement.execute(INSERT_DELETION.formatted(artist.getId()));
            limits.add(timeoutMillis(statement));
            statement.execute(INSERT_TAKEDOWN);
            limits.add(timeoutMillis(statement));
            statement.execute(INSERT_LINK.formatted(artist.getId()));
            limits.add(timeoutMillis(statement));
        });

        assertThat(state).isEqualTo("OK");
        // 다시 걸 때 시작 뒤 경과만큼 줄어드므로 10초 "이하"이고, 0(상한 없음)이 아니다.
        assertThat(limits).allSatisfy(limit -> assertThat(limit).isPositive().isLessThanOrEqualTo(10_000));
    }

    @Test
    void 세션_값이_2분이면_기록_쓰기는_2분_이하이고_링크_추가는_1분_이하다() throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("SET transaction_timeout = '2min'");
                statement.execute("BEGIN");
                statement.execute(INSERT_DELETION.formatted(artist.getId()));
                // 설정값에서 경과만큼 줄어든 값이다. 1시간으로 늘어나지 않는다.
                assertThat(timeoutMillis(statement))
                        .as("기록 쓰기 뒤(ms)")
                        .isPositive()
                        .isLessThanOrEqualTo(120_000);
                statement.execute(INSERT_LINK.formatted(artist.getId()));
                assertThat(timeoutMillis(statement))
                        .as("링크 추가 뒤(ms)")
                        .isPositive()
                        .isLessThanOrEqualTo(60_000);
                statement.execute("ROLLBACK");
            } finally {
                statement.execute("ROLLBACK");
                statement.execute("RESET transaction_timeout");
            }
        }
    }

    @Test
    void 수명은_그_트랜잭션에만_걸리고_커밋과_롤백_뒤_세션_값으로_돌아온다() throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("SET transaction_timeout = 0");
                statement.execute("BEGIN");
                statement.execute(INSERT_DELETION.formatted(artist.getId()));
                statement.execute("COMMIT");
                assertThat(timeoutSetting(statement)).as("0인 세션, 커밋 뒤").isEqualTo("0");
                statement.execute("BEGIN");
                statement.execute(INSERT_TAKEDOWN);
                statement.execute(INSERT_LINK.formatted(artist.getId()));
                statement.execute("ROLLBACK");
                assertThat(timeoutSetting(statement)).as("0인 세션, 롤백 뒤").isEqualTo("0");

                statement.execute("SET transaction_timeout = '2min'");
                statement.execute("BEGIN");
                statement.execute(INSERT_LINK.formatted(artist.getId()));
                statement.execute("COMMIT");
                assertThat(timeoutSetting(statement)).as("2분인 세션, 커밋 뒤").isEqualTo("2min");
            } finally {
                statement.execute("ROLLBACK");
                statement.execute("RESET transaction_timeout");
            }
        }
    }

    @Test
    void 도는_타이머가_길어도_설정값이_더_짧으면_링크_추가는_그_설정값으로_끊긴다() {
        String state = runInSession("1h", statement -> {
            statement.execute("SET LOCAL transaction_timeout = '3s'");
            statement.execute(INSERT_LINK.formatted(artist.getId()));
            statement.execute("SELECT pg_sleep(4.5)");
        });

        assertThat(state).as("설정값만 줄고 도는 타이머가 1시간이면 끊기지 않는다").isEqualTo(TRANSACTION_TIMEOUT);
    }

    @Test
    void 도는_타이머가_길어도_설정값이_더_짧으면_기록_쓰기는_그_설정값으로_끊긴다() {
        String state = runInSession("1h", statement -> {
            statement.execute("SET LOCAL transaction_timeout = '3s'");
            statement.execute(INSERT_DELETION.formatted(artist.getId()));
            statement.execute("SELECT pg_sleep(4.5)");
        });

        assertThat(state).as("설정값만 줄고 도는 타이머가 1시간이면 끊기지 않는다").isEqualTo(TRANSACTION_TIMEOUT);
    }

    @Test
    void 설정값보다_더_오래_지난_트랜잭션의_쓰기는_거절한다() {
        String state = runInSession("5s", statement -> {
            statement.execute("SELECT pg_sleep(2.5)");
            statement.execute("SET LOCAL transaction_timeout = '2s'");
            statement.execute(INSERT_LINK.formatted(artist.getId()));
        });

        assertThat(state).as("남은 시간이 없는 쓰기").isEqualTo(INVALID_TRANSACTION_STATE);
    }

    private static String timeoutSetting(Statement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery("SHOW transaction_timeout")) {
            result.next();
            return result.getString(1);
        }
    }

    /** 이 트랜잭션의 transaction_timeout을 밀리초로 돌려준다. 0이면 상한이 없다. */
    private static long timeoutMillis(Statement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery(
                "SELECT floor(extract(epoch FROM current_setting('transaction_timeout')::interval) * 1000)::bigint")) {
            result.next();
            return result.getLong(1);
        }
    }

    /** 이 트랜잭션의 transaction_timeout을 초로 돌려준다. 0이면 상한이 없다. */
    private static long timeoutSeconds(Statement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery(
                "SELECT extract(epoch FROM current_setting('transaction_timeout')::interval)::bigint")) {
            result.next();
            return result.getLong(1);
        }
    }

    @FunctionalInterface
    interface SqlBlock {
        void run(Statement statement) throws Exception;
    }

    private static void rollbackQuietly(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // transaction_timeout이 연결을 끊은 뒤라 되돌릴 것이 없다
        }
    }

    /**
     * 세션 값을 건 연결에서 BEGIN 뒤 블록을 돌리고 커밋해 "OK"를, DB 오류면 그 SQLState를 돌려준다. 끊긴 연결은 풀이
     * 버리므로 세션 값은 남지 않는다.
     */
    private String runInSession(String sessionTimeout, SqlBlock block) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("SET transaction_timeout = '" + sessionTimeout + "'");
                statement.execute("BEGIN");
                block.run(statement);
                statement.execute("COMMIT");
                return "OK";
            } catch (SQLException e) {
                return e.getSQLState();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                resetQuietly(statement);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void resetQuietly(Statement statement) {
        try {
            statement.execute("ROLLBACK");
            statement.execute("RESET transaction_timeout");
        } catch (SQLException ignored) {
            // transaction_timeout이 연결을 끊은 뒤라 되돌릴 것이 없다
        }
    }

    /** 한 트랜잭션으로 돌려 커밋하고 "OK"를, DB 오류면 되돌리고 그 SQLState를 돌려준다. */
    private String runInTransaction(SqlBlock block) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                block.run(statement);
                connection.commit();
                return "OK";
            } catch (SQLException e) {
                rollbackQuietly(connection);
                return e.getSQLState();
            } catch (Exception e) {
                rollbackQuietly(connection);
                throw new IllegalStateException(e);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
