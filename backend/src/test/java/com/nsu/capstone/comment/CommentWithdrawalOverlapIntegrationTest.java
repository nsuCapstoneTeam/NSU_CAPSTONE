package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 탈퇴 함수 {@code withdraw_account()}와 댓글 작성·답글·수정을 두 커밋 순서로 겹친다(ADR authentication/02 D3, 10 행사 댓글 API §8).
 * 어느 쪽이 먼저 커밋해도 탈퇴한 회원의 본문이 남지 않아야 한다.
 */
class CommentWithdrawalOverlapIntegrationTest extends CommentIntegrationTestBase {

    @Autowired
    DataSource dataSource;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @AfterEach
    void stopThreads() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(10, TimeUnit.SECONDS);
    }

    // 탈퇴가 먼저 커밋: 기다리던 쓰기는 거절되고 본문이 생기거나 바뀌지 않는다

    @Test
    void 탈퇴가_먼저_커밋하면_기다리던_댓글_작성은_403이고_행이_생기지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        MvcResult write =
                writeDuringWithdrawal(() -> postComment(partner, eventId, "본문").andReturn());

        assertThat(write.getResponse().getStatus()).isEqualTo(403);
        assertThat(commentCount()).isZero();
    }

    @Test
    void 탈퇴가_먼저_커밋하면_기다리던_답글은_403이고_답글이_생기지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "본문"));

        MvcResult write =
                writeDuringWithdrawal(() -> postReply(partner, rootId, "답글").andReturn());

        assertThat(write.getResponse().getStatus()).isEqualTo(403);
        assertThat(commentCount()).isEqualTo(1);
        assertNoBodyRemains();
    }

    @Test
    void 탈퇴가_먼저_커밋하면_기다리던_수정은_거절되고_본문이_남지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));

        MvcResult write =
                writeDuringWithdrawal(() -> putComment(partner, id, "고침").andReturn());

        assertThat(write.getResponse().getStatus()).isIn(403, 404);
        assertNoBodyRemains();
    }

    // 쓰기가 먼저 커밋: 탈퇴가 그 커밋을 기다렸다가 새 본문까지 비운다

    @Test
    void 댓글_작성이_먼저면_탈퇴가_기다렸다가_그_댓글의_본문을_비운다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        MvcResult write =
                withdrawalDuringWrite(() -> postComment(partner, eventId, "본문").andReturn());

        assertThat(write.getResponse().getStatus()).isEqualTo(201);
        assertThat(commentCount()).isEqualTo(1);
        assertNoBodyRemains();
    }

    @Test
    void 답글이_먼저면_탈퇴가_기다렸다가_답글의_본문도_비운다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "본문"));

        MvcResult write =
                withdrawalDuringWrite(() -> postReply(partner, rootId, "답글").andReturn());

        assertThat(write.getResponse().getStatus()).isEqualTo(201);
        assertThat(commentCount()).isEqualTo(2);
        assertNoBodyRemains();
    }

    @Test
    void 수정이_먼저면_탈퇴가_기다렸다가_고친_본문을_비운다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));

        MvcResult write =
                withdrawalDuringWrite(() -> putComment(partner, id, "고침").andReturn());

        assertThat(write.getResponse().getStatus()).isEqualTo(200);
        assertNoBodyRemains();
    }

    private void assertNoBodyRemains() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT body, deleted_at FROM event_comments WHERE author_id = ?", partner.getId());
        assertThat(rows).isNotEmpty().allSatisfy(row -> {
            assertThat(row.get("body")).as("본문").isNull();
            assertThat(row.get("deleted_at")).as("지운 시각").isNotNull();
        });
    }

    /** 탈퇴 함수를 부른 트랜잭션이 커밋하기 전에 시작한 쓰기가 기다렸다가 끝난다. */
    private MvcResult writeDuringWithdrawal(Callable<MvcResult> write) throws Exception {
        try (Connection withdrawal = dataSource.getConnection();
                Statement statement = withdrawal.createStatement()) {
            withdrawal.setAutoCommit(false);
            try {
                statement.execute("SELECT withdraw_account('" + partner.getId() + "'::uuid)");
                Future<MvcResult> result = executor.submit(write);
                awaitLockWaiters(1, result);
                withdrawal.commit();
                return result.get(10, TimeUnit.SECONDS);
            } finally {
                withdrawal.rollback();
                withdrawal.setAutoCommit(true);
            }
        }
    }

    /** 쓰기가 users 행을 잡은 채 댓글 표에서 멈춘 사이 탈퇴를 시작한다. 탈퇴는 쓰기의 커밋을 기다린다. */
    private MvcResult withdrawalDuringWrite(Callable<MvcResult> write) throws Exception {
        try (Connection blocker = dataSource.getConnection();
                Statement statement = blocker.createStatement()) {
            blocker.setAutoCommit(false);
            try {
                statement.execute("LOCK TABLE event_comments IN SHARE MODE");
                Future<MvcResult> written = executor.submit(write);
                awaitLockWaiters(1, written);
                Future<String> withdrawal = executor.submit(
                        () -> jdbcTemplate.queryForObject("SELECT withdraw_account(?)", String.class, partner.getId()));
                awaitLockWaiters(2, withdrawal);
                blocker.commit();
                MvcResult result = written.get(10, TimeUnit.SECONDS);
                assertThat(withdrawal.get(10, TimeUnit.SECONDS)).isEqualTo("WITHDRAWN");
                return result;
            } finally {
                blocker.rollback();
                blocker.setAutoCommit(true);
            }
        }
    }

    private void awaitLockWaiters(int expected, Future<?> latest) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
                    Integer.class);
            if (waiting != null && waiting >= expected) {
                return;
            }
            assertThat(latest.isDone()).as("잠금을 기다리지 않고 끝났다").isFalse();
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 연결이 " + expected + "개가 되지 않았다");
    }
}
