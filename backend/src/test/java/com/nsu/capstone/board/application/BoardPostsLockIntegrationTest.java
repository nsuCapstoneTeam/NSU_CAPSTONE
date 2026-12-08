package com.nsu.capstone.board.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.board.BoardPostIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 잠금 하나를 3초까지만 기다린다(14 게시판 API §8.1). 다른 연결이 커밋하지 않은 행을 잡고 있는 동안을 만든다. */
class BoardPostsLockIntegrationTest extends BoardPostIntegrationTestBase {

    private static final PostSubmission VALID = new PostSubmission("FREE", "제목", "본문");

    @Autowired
    BoardPosts posts;

    /** 다른 연결이 {@code sql}을 실행하고 커밋하지 않은 채 {@code release}가 열릴 때까지(최대 15초) 기다린다. */
    private Thread holdOpen(String sql, CountDownLatch locked, CountDownLatch release, Object... args) {
        Thread holder = new Thread(() -> {
            try (Connection connection = jdbcTemplate.getDataSource().getConnection()) {
                connection.setAutoCommit(false);
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    for (int i = 0; i < args.length; i++) {
                        statement.setObject(i + 1, args[i]);
                    }
                    statement.execute();
                    locked.countDown();
                    release.await(15, TimeUnit.SECONDS);
                }
                connection.rollback();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        holder.start();
        return holder;
    }

    @Test
    void 같은_키의_먼저_보낸_작성이_끝나지_않으면_3초쯤_뒤_BOARD_POST_BUSY로_끊고_저장하지_않는다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        UUID key = UUID.randomUUID();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdOpen(
                "INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key, request_hash)"
                        + " VALUES (?, ?, 'FREE', '제목', '본문', ?, ?, ?)",
                locked,
                release,
                uuidV7Generator.generate(),
                writer.getId(),
                Timestamp.from(Instant.parse("2026-12-07T05:00:00Z")),
                key,
                HASH);
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        AtomicReference<Throwable> thrown = new AtomicReference<>();
        long started = System.nanoTime();
        try {
            assertThatThrownBy(() -> posts.create(writer.getId(), key, VALID))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BOARD_POST_BUSY);
                        thrown.set(e);
                    });
        } finally {
            release.countDown();
            holder.join();
        }

        Duration waited = Duration.ofNanos(System.nanoTime() - started);
        assertThat(waited).isBetween(Duration.ofMillis(2500), Duration.ofSeconds(6));
        assertThat(postCount()).isZero();
    }
}
