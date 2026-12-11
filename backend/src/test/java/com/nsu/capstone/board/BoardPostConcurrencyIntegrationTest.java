package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.board.application.BoardPosts;
import com.nsu.capstone.board.application.PostSubmission;
import com.nsu.capstone.identity.domain.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** 게시글 작성·삭제가 겹치거나 잠금을 기다릴 때(14 게시판 API §8·§10). 연결 두 개로 순서를 직접 만든다. */
class BoardPostConcurrencyIntegrationTest extends BoardPostIntegrationTestBase {

    @Autowired
    DataSource dataSource;

    @Autowired
    BoardPosts posts;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    private User writer;

    @BeforeEach
    void newWriter() {
        writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
    }

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    void 같은_키_같은_내용의_작성_둘을_동시에_보내면_둘_다_201이고_같은_글_하나다() throws Exception {
        for (int round = 1; round <= 5; round++) {
            UUID key = UUID.randomUUID();

            var results = race(create(key, "제목"), create(key, "제목"));

            assertThat(results.first().getStatus()).isEqualTo(201);
            assertThat(results.second().getStatus()).isEqualTo(201);
            assertThat(json(results.first()).get("id"))
                    .isEqualTo(json(results.second()).get("id"));
            assertThat(postCount()).isEqualTo(round);
        }
    }

    @Test
    void 같은_키의_동시_작성이_내용이_다르면_하나는_201_하나는_그_id를_담은_422다() throws Exception {
        for (int round = 1; round <= 5; round++) {
            UUID key = UUID.randomUUID();

            var results = race(create(key, "제목 A"), create(key, "제목 B"));

            boolean firstWon = results.first().getStatus() == 201;
            MockHttpServletResponse won = firstWon ? results.first() : results.second();
            MockHttpServletResponse lost = firstWon ? results.second() : results.first();
            assertThat(won.getStatus()).isEqualTo(201);
            assertThat(lost.getStatus()).isEqualTo(422);
            assertThat(json(lost).get("postId")).isEqualTo(json(won).get("id"));
            assertThat(postCount()).isEqualTo(round);
        }
    }

    @Test
    void 같은_키의_작성이_처리_중이면_503이고_Retry_After와_postId가_없다() throws Exception {
        UUID key = UUID.randomUUID();
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            execute(
                    other,
                    "INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key,"
                            + " request_hash) VALUES (?, ?, 'FREE', '제목', '본문', now(), ?, ?)",
                    uuidV7Generator.generate(),
                    writer.getId(),
                    key,
                    HASH);
            busy = timed(create(key, "제목"));
            other.rollback();
        }

        assertBusy(busy);
        assertThat(postCount()).isZero();
    }

    @Test
    void 글_행이_잠겨_있으면_작성자의_삭제는_3초쯤_뒤_503이고_글은_그대로다() throws Exception {
        String id = createdId();
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lock(other, "SELECT id FROM board_posts WHERE id = ?::uuid FOR UPDATE", id);
            busy = timed(remove(writer, id));
            other.rollback();
        }

        assertBusy(busy);
        assertThat(isDeleted(id)).isFalse();
        deleteBoard(writer, id)
                .andExpect(
                        result -> assertThat(result.getResponse().getStatus()).isEqualTo(204));
    }

    @Test
    void 글_행이_잠겨_있어도_작성자가_아닌_사람의_삭제는_기다리지_않고_403이다() throws Exception {
        String id = createdId();
        User stranger = partnerWithProfile("other@example.com", "다른 기획", "다른 기획사");
        Timed denied;
        try (Connection other = dataSource.getConnection()) {
            lock(other, "SELECT id FROM board_posts WHERE id = ?::uuid FOR UPDATE", id);
            denied = timed(remove(stranger, id));
            other.rollback();
        }

        assertThat(denied.response().getStatus()).isEqualTo(403);
        assertThat(denied.waited()).isLessThan(Duration.ofMillis(2000));
    }

    @Test
    void 작성자의_users_행이_잠겨_있어도_삭제는_기다리지_않고_204다() throws Exception {
        String id = createdId();
        Timed deleted;
        try (Connection other = dataSource.getConnection()) {
            lock(
                    other,
                    "SELECT id FROM users WHERE id = ?::uuid FOR UPDATE",
                    writer.getId().toString());
            deleted = timed(remove(writer, id));
            other.rollback();
        }

        assertThat(deleted.response().getStatus()).isEqualTo(204);
        assertThat(deleted.waited()).isLessThan(Duration.ofMillis(2000));
    }

    @Test
    void 같은_글의_삭제_둘을_동시에_보내면_둘_다_204다() throws Exception {
        for (int round = 0; round < 5; round++) {
            String id = createdId();

            var results = race(remove(writer, id), remove(writer, id));

            assertThat(results.first().getStatus()).isEqualTo(204);
            assertThat(results.second().getStatus()).isEqualTo(204);
            assertThat(isDeleted(id)).isTrue();
        }
    }

    @Test
    void users_행이_잠겨_있으면_작성은_3초쯤_뒤_503이고_잠금이_풀리면_같은_요청이_된다() throws Exception {
        UUID key = UUID.randomUUID();
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lock(
                    other,
                    "SELECT id FROM users WHERE id = ?::uuid FOR UPDATE",
                    writer.getId().toString());
            busy = timed(create(key, "제목"));
            other.rollback();
        }

        assertBusy(busy);
        assertThat(postCount()).isZero();
        assertThat(create(key, "제목").call().getStatus()).isEqualTo(201);
    }

    @Test
    void 탈퇴가_커밋되지_않은_동안_작성은_기다리고_커밋_뒤_403이며_행이_생기지_않는다() throws Exception {
        try (Connection other = dataSource.getConnection()) {
            lock(
                    other,
                    "UPDATE users SET status = 'WITHDRAWN' WHERE id = ?::uuid",
                    writer.getId().toString());

            Future<MockHttpServletResponse> write = executor.submit(create(UUID.randomUUID(), "제목"));
            awaitBlockedBackend("FOR SHARE");
            assertThat(write.isDone()).isFalse();
            other.commit();

            assertThat(write.get(5, TimeUnit.SECONDS).getStatus()).isEqualTo(403);
        }
        assertThat(postCount()).isZero();
    }

    @Test
    void 작성_트랜잭션이_users_행을_잡은_동안_다른_연결의_상태_변경은_그_커밋을_기다린다() {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            posts.create(writer.getId(), UUID.randomUUID(), new PostSubmission("FREE", "제목", "본문"));

            try (Connection other = dataSource.getConnection()) {
                other.setAutoCommit(false);
                // SET LOCAL이라 이 트랜잭션이 끝나면 사라진다. 세션 값으로 두면 풀로 돌아간 연결이 물려받는다
                execute(other, "SET LOCAL lock_timeout = '500ms'");
                assertThatThrownBy(() -> execute(
                                other,
                                "UPDATE users SET status = 'SUSPENDED' WHERE id = ?::uuid",
                                writer.getId().toString()))
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("55P03"));
                other.rollback();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 글_행이_잠겨_있으면_작성자의_수정은_3초쯤_뒤_503이고_글은_그대로다_작성자가_아닌_사람은_기다리지_않고_403이다()
            throws Exception {
        String id = createdId();
        User stranger = partnerWithProfile("other@example.com", "다른 기획", "다른 기획사");
        Timed busy;
        Timed denied;
        try (Connection other = dataSource.getConnection()) {
            lock(other, "SELECT id FROM board_posts WHERE id = ?::uuid FOR UPDATE", id);
            denied = timed(edit(stranger, id, "남이 고침"));
            busy = timed(edit(writer, id, "고침"));
            other.rollback();
        }

        assertThat(denied.response().getStatus()).isEqualTo(403);
        assertThat(denied.waited()).isLessThan(Duration.ofMillis(2000));
        assertBusy(busy);
        assertThat(titleOf(id)).isEqualTo("제목");
        assertThat(edit(writer, id, "고침").call().getStatus()).isEqualTo(200);
    }

    @Test
    void users_행이_잠겨_있으면_수정은_3초쯤_뒤_503이고_글은_그대로다() throws Exception {
        String id = createdId();
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lock(
                    other,
                    "SELECT id FROM users WHERE id = ?::uuid FOR UPDATE",
                    writer.getId().toString());
            busy = timed(edit(writer, id, "고침"));
            other.rollback();
        }

        assertBusy(busy);
        assertThat(titleOf(id)).isEqualTo("제목");
    }

    @Test
    void 같은_글의_수정_둘을_동시에_보내면_둘_다_200이고_마지막_저장_하나의_분류_제목_본문이_통째로_남는다() throws Exception {
        for (int round = 0; round < 5; round++) {
            String id = createdId();

            var results = race(
                    () -> response(putBoard(writer, id, "FREE", "제목 A", "본문 A")),
                    () -> response(putBoard(writer, id, "RECRUITMENT", "제목 B", "본문 B")));

            assertThat(results.first().getStatus()).isEqualTo(200);
            assertThat(results.second().getStatus()).isEqualTo(200);
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT category || '/' || title || '/' || body FROM board_posts WHERE id = ?::uuid",
                            String.class,
                            id))
                    .isIn("FREE/제목 A/본문 A", "RECRUITMENT/제목 B/본문 B");
        }
    }

    @Test
    void 지우는_트랜잭션이_커밋되기_전에_온_수정은_기다렸다가_404이고_지운_글은_그대로다() throws Exception {
        String id = createdId();
        try (Connection other = dataSource.getConnection()) {
            lock(
                    other,
                    "UPDATE board_posts SET title = NULL, body = NULL, request_hash = NULL, edited_at = NULL,"
                            + " deleted_at = now() WHERE id = ?::uuid",
                    id);

            Future<MockHttpServletResponse> edit = executor.submit(edit(writer, id, "고침"));
            awaitBlockedBackend("FOR NO KEY UPDATE");
            assertThat(edit.isDone()).isFalse();
            other.commit();

            assertThat(edit.get(5, TimeUnit.SECONDS).getStatus()).isEqualTo(404);
        }
        assertThat(isDeleted(id)).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT title IS NULL AND edited_at IS NULL FROM board_posts WHERE id = ?::uuid",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void 수정_트랜잭션이_글_행을_잡은_동안에도_다른_연결의_FK_검사용_KEY_SHARE_잠금은_기다리지_않는다() throws Exception {
        String id = createdId();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            posts.edit(writer.getId(), UUID.fromString(id), new PostSubmission("FREE", "고침", "본문"));

            try (Connection other = dataSource.getConnection()) {
                other.setAutoCommit(false);
                execute(other, "SELECT id FROM board_posts WHERE id = ?::uuid FOR KEY SHARE NOWAIT", id);
                other.rollback();
            } catch (SQLException e) {
                throw new AssertionError("수정이 행의 키 잠금을 막았다: " + e.getSQLState(), e);
            }
        });
        assertThat(titleOf(id)).isEqualTo("고침");
    }

    @Test
    void 수정이_커밋되지_않은_동안_처음_키와_처음_내용의_작성은_기다리지_않고_글을_돌려준다() throws Exception {
        UUID key = UUID.randomUUID();
        String id = json(create(key, "제목").call()).get("id").asString();
        try (Connection other = dataSource.getConnection()) {
            lock(other, "SELECT id FROM board_posts WHERE id = ?::uuid FOR NO KEY UPDATE", id);

            Timed again = timed(create(key, "제목"));
            other.rollback();

            assertThat(again.response().getStatus()).isEqualTo(201);
            assertThat(json(again.response()).get("id").asString()).isEqualTo(id);
            assertThat(again.waited()).isLessThan(Duration.ofMillis(2000));
        }
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 수정이_커밋되지_않은_동안_같은_키의_작성은_기다렸다가_커밋된_내용으로_201이다() throws Exception {
        UUID key = UUID.randomUUID();
        String id = json(create(key, "제목").call()).get("id").asString();
        try (Connection other = dataSource.getConnection()) {
            lock(
                    other,
                    "UPDATE board_posts SET title = '고친 제목', edited_at = now() WHERE id = ?::uuid",
                    id);

            Future<MockHttpServletResponse> again = executor.submit(create(key, "제목"));
            awaitBlockedBackend("idempotency_key");
            assertThat(again.isDone()).isFalse();
            other.commit();

            MockHttpServletResponse response = again.get(5, TimeUnit.SECONDS);
            assertThat(response.getStatus()).isEqualTo(201);
            assertThat(json(response).get("title").asString()).isEqualTo("고친 제목");
        }
    }

    @Test
    void 탈퇴가_커밋되지_않은_동안_수정은_기다리고_커밋_뒤_403이며_글은_그대로다() throws Exception {
        String id = createdId();
        try (Connection other = dataSource.getConnection()) {
            lock(
                    other,
                    "UPDATE users SET status = 'WITHDRAWN' WHERE id = ?::uuid",
                    writer.getId().toString());

            Future<MockHttpServletResponse> edit = executor.submit(edit(writer, id, "고침"));
            awaitBlockedBackend("FOR SHARE");
            assertThat(edit.isDone()).isFalse();
            other.commit();

            assertThat(edit.get(5, TimeUnit.SECONDS).getStatus()).isEqualTo(403);
        }
        assertThat(titleOf(id)).isEqualTo("제목");
    }

    private record Pair(MockHttpServletResponse first, MockHttpServletResponse second) {}

    private record Timed(MockHttpServletResponse response, Duration waited) {}

    private Callable<MockHttpServletResponse> create(UUID key, String title) {
        return () -> response(postBoard(writer, key, "FREE", title, "본문"));
    }

    private Callable<MockHttpServletResponse> edit(User caller, String id, String title) {
        return () -> response(putBoard(caller, id, "FREE", title, "본문"));
    }

    private String titleOf(String id) {
        return jdbcTemplate.queryForObject("SELECT title FROM board_posts WHERE id = ?::uuid", String.class, id);
    }

    private Callable<MockHttpServletResponse> remove(User caller, String id) {
        return () -> response(deleteBoard(caller, id));
    }

    private static MockHttpServletResponse response(ResultActions actions) {
        return actions.andReturn().getResponse();
    }

    private Pair race(Callable<MockHttpServletResponse> first, Callable<MockHttpServletResponse> second)
            throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Future<MockHttpServletResponse> one = executor.submit(() -> {
            start.await(5, TimeUnit.SECONDS);
            return first.call();
        });
        Future<MockHttpServletResponse> two = executor.submit(() -> {
            start.await(5, TimeUnit.SECONDS);
            return second.call();
        });
        return new Pair(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS));
    }

    /** 다른 스레드에서 부른다. 잠금 상한이 빠져 끝나지 않으면 10초 뒤 실패하고, 호출한 쪽의 잠금 연결이 닫힌다. */
    private Timed timed(Callable<MockHttpServletResponse> call) throws Exception {
        long started = System.nanoTime();
        MockHttpServletResponse response = executor.submit(call).get(10, TimeUnit.SECONDS);
        return new Timed(response, Duration.ofNanos(System.nanoTime() - started));
    }

    private void assertBusy(Timed busy) throws Exception {
        assertThat(busy.response().getStatus()).isEqualTo(503);
        assertThat(json(busy.response()).get("code").asString()).isEqualTo("BOARD_POST_BUSY");
        assertThat(json(busy.response()).has("postId")).isFalse();
        assertThat(busy.response().getHeader("Retry-After")).isNull();
        assertThat(busy.waited()).isBetween(Duration.ofMillis(2500), Duration.ofSeconds(6));
    }

    private JsonNode json(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString());
    }

    private String createdId() throws Exception {
        return json(create(UUID.randomUUID(), "제목").call()).get("id").asString();
    }

    private boolean isDeleted(String id) {
        return jdbcTemplate.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM board_posts WHERE id = ?::uuid", Boolean.class, id);
    }

    /** 트랜잭션을 열고 문장 하나로 행 잠금을 잡는다. 커밋·롤백은 호출한 쪽이 한다. */
    private static void lock(Connection connection, String sql, Object arg) throws SQLException {
        connection.setAutoCommit(false);
        execute(connection, sql, arg);
    }

    private static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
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
