package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;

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

    private Callable<MvcResult> postCommentCall(String eventId, String body) {
        return () -> postComment(partner, eventId, body).andReturn();
    }

    private static void update(Connection connection, String sql, String arg) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, arg);
            statement.executeUpdate();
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
