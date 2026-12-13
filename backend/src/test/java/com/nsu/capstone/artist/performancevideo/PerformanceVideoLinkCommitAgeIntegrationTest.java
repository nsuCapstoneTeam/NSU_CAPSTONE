package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 17 §9 "지운 링크 기록"의 커밋 검사. 두 기록 표와 링크 표에 지연 제약 트리거가 있고, 트랜잭션이 시작된 지 한도가 지난 뒤
 * 커밋하면 DB가 커밋을 거절한다(ADR external_links/01 15번). {@code transaction_timeout}은 읽지도 바꾸지도 않는다.
 */
class PerformanceVideoLinkCommitAgeIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String INVALID_TRANSACTION_STATE = "25000";
    private static final String PROBE_TABLE = "commit_age_probe";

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

    /** 검사 함수를 짧은 한도로 건 시험 제약 트리거가 달린 작은 표. 테스트가 끝나면 지운다. */
    private void createProbeTable() {
        jdbcTemplate.execute("CREATE TABLE " + PROBE_TABLE + " (id INT)");
        jdbcTemplate.execute("CREATE CONSTRAINT TRIGGER trg_" + PROBE_TABLE + "_commit_age"
                + " AFTER INSERT ON " + PROBE_TABLE
                + " DEFERRABLE INITIALLY DEFERRED"
                + " FOR EACH ROW EXECUTE FUNCTION performance_video_links_check_commit_age('1 second')");
    }

    @AfterEach
    void dropProbeTable() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS " + PROBE_TABLE);
        jdbcTemplate.execute("DROP FUNCTION IF EXISTS commit_age_probe_slow()");
    }

    @Test
    void 커밋_검사_트리거_셋은_지연_제약_트리거이고_한도와_이벤트가_정해진_대로다() {
        List<String> triggers = jdbcTemplate.queryForList("""
                SELECT c.relname || ' ' || t.tgname
                       || ' ' || CASE WHEN t.tgtype & 2 <> 0 THEN 'BEFORE' ELSE 'AFTER' END
                       || ' ' || concat_ws('+',
                              CASE WHEN t.tgtype & 4 <> 0 THEN 'INSERT' END,
                              CASE WHEN t.tgtype & 16 <> 0 THEN 'UPDATE' END,
                              CASE WHEN t.tgtype & 8 <> 0 THEN 'DELETE' END)
                       || ' constraint=' || (t.tgconstraint <> 0)
                       || ' deferrable=' || t.tgdeferrable
                       || ' initdeferred=' || t.tginitdeferred
                       || ' args=' || trim(trailing '\\000' FROM encode(t.tgargs, 'escape'))
                FROM pg_trigger t
                JOIN pg_class c ON c.oid = t.tgrelid
                JOIN pg_proc p ON p.oid = t.tgfoid
                WHERE p.proname = 'performance_video_links_check_commit_age'""", String.class);

        assertThat(triggers)
                .containsExactlyInAnyOrder(
                        "performance_video_links trg_performance_video_links_commit_age AFTER INSERT"
                                + " constraint=true deferrable=true initdeferred=true args=1 minute",
                        "performance_video_link_deletions trg_performance_video_link_deletions_commit_age AFTER"
                                + " INSERT+UPDATE constraint=true deferrable=true initdeferred=true args=1 hour",
                        "performance_video_link_takedowns trg_performance_video_link_takedowns_commit_age AFTER"
                                + " INSERT+UPDATE constraint=true deferrable=true initdeferred=true args=1 hour");
    }

    @Test
    void 트랜잭션_시간을_다시_거는_옛_함수와_BEFORE_트리거는_없다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT proname FROM pg_proc WHERE proname IN"
                                + " ('performance_video_links_bound_transaction',"
                                + " 'performance_video_links_bound_record_write')",
                        String.class))
                .isEmpty();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT tgname FROM pg_trigger WHERE tgname LIKE '%bound\\_transaction'", String.class))
                .isEmpty();
    }

    @Test
    void 한도_안에_쓰고_바로_커밋하면_통과한다() {
        createProbeTable();
        String state = runInTransaction(statement -> statement.execute("INSERT INTO " + PROBE_TABLE + " VALUES (1)"));

        assertThat(state).isEqualTo("OK");
        assertThat(probeRows()).isOne();
    }

    @Test
    void 한도_안에_쓴_뒤_한도를_넘겨_커밋하면_커밋을_거절하고_행이_남지_않는다() {
        createProbeTable();
        String state = runInTransaction(statement -> {
            statement.execute("INSERT INTO " + PROBE_TABLE + " VALUES (1)");
            statement.execute("SELECT pg_sleep(1.5)");
        });

        assertThat(state).isEqualTo(INVALID_TRANSACTION_STATE);
        assertThat(probeRows()).isZero();
    }

    @Test
    void 시작한_뒤_한도를_넘겨_쓰고_커밋해도_커밋을_거절한다() {
        createProbeTable();
        String state = runInTransaction(statement -> {
            statement.execute("SELECT pg_sleep(1.5)");
            statement.execute("INSERT INTO " + PROBE_TABLE + " VALUES (1)");
        });

        assertThat(state).isEqualTo(INVALID_TRANSACTION_STATE);
        assertThat(probeRows()).isZero();
    }

    @Test
    void 운영자가_줄인_transaction_timeout은_링크_삭제와_기록_쓰기_뒤에도_그대로다() {
        AtomicReference<String> limit = new AtomicReference<>();

        String state = runInTransaction(statement -> {
            statement.execute("SET LOCAL transaction_timeout = '10s'");
            statement.execute(INSERT_LINK.formatted(artist.getId()));
            statement.execute("DELETE FROM performance_video_links WHERE artist_id = '" + artist.getId() + "'");
            limit.set(timeoutSetting(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(limit.get()).isEqualTo("10s");
    }

    @Test
    void 첫_기록_쓰기_뒤_운영자가_줄인_transaction_timeout을_다음_기록_쓰기가_덮지_않는다() {
        AtomicReference<String> limit = new AtomicReference<>();

        String state = runInTransaction(statement -> {
            statement.execute(INSERT_DELETION.formatted(artist.getId()));
            statement.execute("SET LOCAL transaction_timeout = '5s'");
            statement.execute(INSERT_TAKEDOWN);
            limit.set(timeoutSetting(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(limit.get()).isEqualTo("5s");
    }

    @Test
    void 아무_설정이_없으면_링크_추가와_기록_쓰기_뒤에도_transaction_timeout은_0이다() {
        AtomicReference<String> limit = new AtomicReference<>();

        String state = runInTransaction(statement -> {
            statement.execute(INSERT_LINK.formatted(artist.getId()));
            statement.execute(INSERT_DELETION.formatted(artist.getId()));
            statement.execute(INSERT_TAKEDOWN);
            limit.set(timeoutSetting(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(limit.get()).isEqualTo("0");
    }

    @Test
    void 탈퇴도_transaction_timeout을_바꾸지_않고_커밋되어_링크와_기록이_지워진다() {
        insertYoutubeRows(artist, 3);
        AtomicReference<String> limit = new AtomicReference<>();

        String state = runInTransaction(statement -> {
            statement.execute("SET LOCAL transaction_timeout = '7s'");
            statement.execute("UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'");
            limit.set(timeoutSetting(statement));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(limit.get()).isEqualTo("7s");
        assertThat(linkRows(artist)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .as("탈퇴가 지운 링크 기록")
                .isZero();
    }

    @Test
    void 시작한_뒤_기다린_트랜잭션에서_여러_아티스트의_링크_여러_행을_한_번에_지워도_커밋되고_기록이_모두_남는다() {
        User second = newUser(UserRole.ARTIST, "commit-second@example.com");
        User third = newUser(UserRole.ARTIST, "commit-third@example.com");
        insertYoutubeRows(artist, 10);
        insertYoutubeRows(second, 10);
        insertYoutubeRows(third, 10);

        String state = runInTransaction(statement -> {
            statement.execute("SELECT pg_sleep(1)");
            statement.execute("DELETE FROM performance_video_links WHERE artist_id IN ('" + artist.getId() + "', '"
                    + second.getId() + "', '" + third.getId() + "')");
        });

        assertThat(state).isEqualTo("OK");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id IN (?, ?, ?)",
                        Long.class,
                        artist.getId(),
                        second.getId(),
                        third.getId()))
                .as("지운 링크 기록")
                .isEqualTo(30L);
    }

    @Test
    void 시작한_뒤_기다린_트랜잭션에서_runbook_신고_처리_SQL이_여러_아티스트의_같은_영상을_지워도_커밋된다() {
        User second = newUser(UserRole.ARTIST, "commit-second@example.com");
        User third = newUser(UserRole.ARTIST, "commit-third@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        insertRow(second, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        insertRow(third, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");

        String state = runInTransaction(statement -> {
            statement.execute("SELECT pg_sleep(1)");
            PerformanceVideoLinkRunbookSql.run(
                    statement.getConnection(),
                    PerformanceVideoLinkRunbookSql.withoutCommit(PerformanceVideoLinkRunbookSql.takedownSteps()),
                    PerformanceVideoLinkRunbookSql.takedownVariables("YOUTUBE", YOUTUBE_ID, "ALL"));
        });

        assertThat(state).isEqualTo("OK");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id IN (?, ?, ?)",
                        Long.class,
                        artist.getId(),
                        second.getId(),
                        third.getId()))
                .as("지운 링크 기록")
                .isEqualTo(3L);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("신고 처리 기록")
                .isEqualTo(1L);
    }

    @Test
    void 커밋_문장_안에서_한도를_넘겨도_검사_시각은_문장_시작이_아니라_지금이라_거절한다() {
        createProbeTable();
        jdbcTemplate.execute("CREATE FUNCTION commit_age_probe_slow() RETURNS trigger LANGUAGE plpgsql AS"
                + " $$ BEGIN PERFORM pg_sleep(1.5); RETURN NULL; END $$");
        // 이름 순으로 먼저 도는 지연 트리거가 커밋 문장 안에서 한도를 넘긴 뒤에 검사가 돈다.
        jdbcTemplate.execute("CREATE CONSTRAINT TRIGGER trg_" + PROBE_TABLE + "_a_slow"
                + " AFTER INSERT ON " + PROBE_TABLE
                + " DEFERRABLE INITIALLY DEFERRED"
                + " FOR EACH ROW EXECUTE FUNCTION commit_age_probe_slow()");

        String state = runInTransaction(statement -> statement.execute("INSERT INTO " + PROBE_TABLE + " VALUES (1)"));

        assertThat(state).isEqualTo(INVALID_TRANSACTION_STATE);
        assertThat(probeRows()).isZero();
    }

    private long probeRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + PROBE_TABLE, Long.class);
    }

    private static String timeoutSetting(Statement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery("SHOW transaction_timeout")) {
            result.next();
            return result.getString(1);
        }
    }

    @FunctionalInterface
    interface SqlBlock {
        void run(Statement statement) throws Exception;
    }

    /** 한 트랜잭션으로 돌려 커밋하고 "OK"를, DB 오류(커밋 거절 포함)면 되돌리고 그 SQLState를 돌려준다. */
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

    private static void rollbackQuietly(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // 서버가 이미 트랜잭션을 끝냈으면 되돌릴 것이 없다
        }
    }
}
