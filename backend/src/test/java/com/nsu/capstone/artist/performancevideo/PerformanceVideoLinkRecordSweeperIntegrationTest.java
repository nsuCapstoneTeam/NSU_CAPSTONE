package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17 §9 "기록 예약 정리", ADR external_links/01 15번: 새 삭제·신고가 없어도 서버의 예약 작업이 두 기록 표에서 35일보다 오래된 기록을 지운다.
 * 예약 시각을 기다리지 않고 {@code sweep()}을 직접 부른다.
 */
class PerformanceVideoLinkRecordSweeperIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Autowired
    PerformanceVideoLinkRecordSweeper sweeper;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    DataSource dataSource;

    @Test
    void 새_삭제나_신고_없이도_두_기록_표의_35일_넘은_기록만_지우고_35일_안의_기록은_남긴다() {
        insertDeletionRecords(3, "36 days");
        insertDeletionRecords(2, "34 days");
        insertTakedownRecords(3, "36 days");
        insertTakedownRecords(2, "34 days");

        sweeper.sweep();

        assertThat(count("performance_video_link_deletions")).as("지운 링크 기록").isEqualTo(2);
        assertThat(count("performance_video_link_takedowns")).as("신고 처리 기록").isEqualTo(2);
        assertThat(expired("performance_video_link_deletions", "deleted_at")).isZero();
        assertThat(expired("performance_video_link_takedowns", "recorded_at")).isZero();
    }

    @Test
    void 만료_기록이_100개를_넘어도_한_실행에서_두_표_모두_지운다() {
        insertDeletionRecords(250, "36 days");
        insertTakedownRecords(250, "36 days");
        insertDeletionRecords(1, "34 days");

        sweeper.sweep();

        assertThat(count("performance_video_link_deletions")).as("지운 링크 기록").isEqualTo(1);
        assertThat(count("performance_video_link_takedowns")).as("신고 처리 기록").isZero();
    }

    @Test
    void 다른_연결이_잠근_만료_기록은_기다리지_않고_건너뛰고_나머지는_지운다() throws Exception {
        insertDeletionRecords(5, "36 days");
        insertTakedownRecords(5, "36 days");
        String lockedDeletion = jdbcTemplate.queryForObject(
                "SELECT id::text FROM performance_video_link_deletions LIMIT 1", String.class);
        String lockedTakedown = jdbcTemplate.queryForObject(
                "SELECT id::text FROM performance_video_link_takedowns LIMIT 1", String.class);

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("SELECT 1 FROM performance_video_link_deletions WHERE id = '" + lockedDeletion
                        + "' FOR UPDATE");
                statement.execute("SELECT 1 FROM performance_video_link_takedowns WHERE id = '" + lockedTakedown
                        + "' FOR UPDATE");

                long started = System.nanoTime();
                sweeper.sweep();
                Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

                assertThat(elapsed).as("잠긴 기록을 기다리지 않고 끝난 시간").isLessThan(Duration.ofSeconds(2));
            } finally {
                holder.rollback();
            }
        }

        assertThat(jdbcTemplate.queryForList("SELECT id::text FROM performance_video_link_deletions", String.class))
                .as("남은 지운 링크 기록")
                .containsExactly(lockedDeletion);
        assertThat(jdbcTemplate.queryForList("SELECT id::text FROM performance_video_link_takedowns", String.class))
                .as("남은 신고 처리 기록")
                .containsExactly(lockedTakedown);
    }

    @Test
    void 다른_연결이_링크_표를_SHARE_ROW_EXCLUSIVE로_잡고_있으면_아무_기록도_지우지_않고_예외_없이_끝난다() throws Exception {
        insertDeletionRecords(5, "36 days");
        insertTakedownRecords(5, "36 days");

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("LOCK TABLE performance_video_links IN SHARE ROW EXCLUSIVE MODE");

                assertThatCode(sweeper::sweep).as("잠금 대기 초과로 끝난 실행").doesNotThrowAnyException();
            } finally {
                holder.rollback();
            }
        }

        assertThat(count("performance_video_link_deletions")).as("지운 링크 기록").isEqualTo(5);
        assertThat(count("performance_video_link_takedowns")).as("신고 처리 기록").isEqualTo(5);
    }

    @Test
    void 두_실행이_동시에_돌아도_둘_다_예외_없이_끝나고_만료_기록이_모두_지워진다() throws Exception {
        insertDeletionRecords(1000, "36 days");
        insertTakedownRecords(1000, "36 days");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);
        try {
            List<Future<Void>> runs = new ArrayList<>();
            for (int run = 0; run < 2; run++) {
                runs.add(executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    sweeper.sweep();
                    return null;
                }));
            }
            for (Future<Void> run : runs) {
                run.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(count("performance_video_link_deletions")).as("지운 링크 기록").isZero();
        assertThat(count("performance_video_link_takedowns")).as("신고 처리 기록").isZero();
    }

    /** 정리 트리거가 이 삽입에서 돌지 않게, 트리거를 끈 트랜잭션에서 {@code age} 전의 기록을 넣는다. */
    private void insertDeletionRecords(int count, String age) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                            + " SELECT gen_random_uuid(), gen_random_uuid(), now() - CAST(? AS interval) - n * interval '1 second'"
                            + " FROM generate_series(1, ?) AS n",
                    age,
                    count);
        });
    }

    private void insertTakedownRecords(int count, String age) {
        jdbcTemplate.update(
                "INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                        + " SELECT 'YOUTUBE', 'AAAAAAAAA01', NULL, now() - CAST(? AS interval) - n * interval '1 second'"
                        + " FROM generate_series(1, ?) AS n",
                age,
                count);
    }

    private long count(String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private long expired(String table, String column) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE " + column + " < now() - interval '35 days'", Long.class);
    }
}
