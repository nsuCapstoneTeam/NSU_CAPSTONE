package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/** 쓰기와 다른 트랜잭션이 겹칠 때(10 행사 댓글 API §8). 연결 두 개로 잠금 순서를 직접 만든다. */
class CommentConcurrencyIntegrationTest extends CommentIntegrationTestBase {

    @Autowired
    DataSource dataSource;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @Test
    void 탈퇴가_커밋되지_않은_동안_쓰기는_기다리고_커밋_뒤_403이며_행이_생기지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(
                    other,
                    "UPDATE users SET status = 'WITHDRAWN' WHERE id = ?::uuid",
                    partner.getId().toString());

            Future<MvcResult> write = executor.submit(postCommentCall(eventId, "본문"));
            awaitBlockedBackend("FOR SHARE");
            assertThat(write.isDone()).as("탈퇴가 끝나기 전에는 쓰기가 끝나지 않는다").isFalse();
            other.commit();

            assertThat(write.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(403);
        }
        assertThat(commentCount()).isZero();
    }

    @Test
    void 쓰기가_users_행을_잡은_동안_다른_연결의_상태_변경은_그_커밋을_기다린다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        try (Connection eventLock = dataSource.getConnection();
                Connection statusChange = dataSource.getConnection()) {
            // 행사 행을 잠가 쓰기를 FK 검사에서 멈춘다. 그때 쓰기는 이미 users 행을 FOR SHARE로 잡고 있다.
            eventLock.setAutoCommit(false);
            update(eventLock, "SELECT id FROM events WHERE id = ?::uuid FOR UPDATE", eventId);
            Future<MvcResult> write = executor.submit(postCommentCall(eventId, "본문"));
            awaitBlockedBackend("INSERT INTO event_comments");

            update(statusChange, "SET lock_timeout = '500ms'", null);
            assertThatThrownBy(() -> update(
                            statusChange,
                            "UPDATE users SET status = 'SUSPENDED' WHERE id = ?::uuid",
                            partner.getId().toString()))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            e -> assertThat(e.getSQLState())
                                    .as("lock_not_available")
                                    .isEqualTo("55P03"));

            eventLock.rollback();
            assertThat(write.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
        }
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void users_행을_다른_연결이_쥐고_있으면_쓰기는_3초_뒤_503_COMMENT_BUSY이고_아무것도_바뀌지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        MvcResult busy;
        long waitedMillis;
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(
                    other,
                    "SELECT id FROM users WHERE id = ?::uuid FOR UPDATE",
                    partner.getId().toString());

            long start = System.nanoTime();
            busy = executor.submit(postCommentCall(eventId, "본문")).get(10, TimeUnit.SECONDS);
            waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        }

        assertThat(busy.getResponse().getStatus()).isEqualTo(503);
        assertThat(objectMapper
                        .readTree(busy.getResponse().getContentAsString())
                        .get("code")
                        .asString())
                .isEqualTo("COMMENT_BUSY");
        assertThat(busy.getResponse().getHeader("Retry-After")).isNull();
        assertThat(waitedMillis).as("잠금 하나를 약 3초 기다린다").isBetween(2_500L, 6_000L);
        assertThat(commentCount()).isZero();
        // 연결이 풀로 돌아왔으면 잠금이 풀린 뒤 같은 요청이 된다
        postComment(partner, eventId, "다시").andExpect(status().isCreated());
    }

    private Callable<MvcResult> postCommentCall(String eventId, String body) {
        return () -> postComment(partner, eventId, body).andReturn();
    }

    /** 문장 하나를 실행한다. {@code arg}가 있으면 첫 {@code ?}에 넣는다. SELECT도 실행만 하고 결과는 버린다. */
    private static void update(Connection connection, String sql, String arg) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            if (arg != null) {
                statement.setString(1, arg);
            }
            statement.execute();
        }
    }

    /** 잠금을 기다리는 다른 연결의 문장 중 {@code queryPart}가 들어간 것이 나타날 때까지 최대 5초 기다린다. */
    private void awaitBlockedBackend(String queryPart) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Integer.class,
                    "%" + queryPart + "%");
            if (blocked != null && blocked > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryPart);
    }
}
