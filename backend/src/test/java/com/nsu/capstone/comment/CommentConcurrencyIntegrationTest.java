package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.identity.domain.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 쓰기와 다른 트랜잭션이 겹칠 때(10 행사 댓글 API §8). 연결 두 개로 잠금 순서를 직접 만든다. */
class CommentConcurrencyIntegrationTest extends CommentIntegrationTestBase {

    @Autowired
    DataSource dataSource;

    @Autowired
    EventRepository events;

    @Autowired
    PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    ArtistProfiles artistProfileReader;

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

            // SET LOCAL이라 이 트랜잭션이 끝나면 사라진다. 세션 값으로 두면 풀로 돌아간 연결을 다른 테스트가 물려받는다
            statusChange.setAutoCommit(false);
            update(statusChange, "SET LOCAL lock_timeout = '500ms'", null);
            assertThatThrownBy(() -> update(
                            statusChange,
                            "UPDATE users SET status = 'SUSPENDED' WHERE id = ?::uuid",
                            partner.getId().toString()))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            e -> assertThat(e.getSQLState())
                                    .as("lock_not_available")
                                    .isEqualTo("55P03"));
            statusChange.rollback();

            eventLock.rollback();
            assertThat(write.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
        }
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void users_행을_다른_연결이_쥐고_있으면_쓰기는_3초_뒤_503_COMMENT_BUSY이고_아무것도_바뀌지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lockUser(other);
            busy = timed(postCommentCall(eventId, "본문"));
        }

        assertBusy(busy);
        assertThat(commentCount()).isZero();
        // 연결이 풀로 돌아왔으면 잠금이 풀린 뒤 같은 요청이 된다
        postComment(partner, eventId, "다시").andExpect(status().isCreated());
    }

    @Test
    void 행사_행을_다른_연결이_FOR_UPDATE로_잡으면_쓰기는_3초_뒤_503이고_행이_생기지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(other, "SELECT id FROM events WHERE id = ?::uuid FOR UPDATE", eventId);
            busy = timed(postCommentCall(eventId, "본문"));
        }

        assertBusy(busy);
        assertThat(commentCount()).isZero();
    }

    @Test
    void 행사_수정이_행사_행을_잠근_동안에도_쓰기는_201이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        // 앱의 PESSIMISTIC_WRITE는 PostgreSQL에서 FOR NO KEY UPDATE라 댓글의 FK 검사(FOR KEY SHARE)를 막지 않는다
        MvcResult write = new TransactionTemplate(transactionManager).execute(tx -> {
            events.findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(UUID.fromString(eventId), partner.getId())
                    .orElseThrow();
            try {
                return timed(postCommentCall(eventId, "본문")).result();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });

        assertThat(write.getResponse().getStatus()).isEqualTo(201);
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void users_행을_다른_연결이_쥐고_있으면_답글도_3초_뒤_503이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "본문"));
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lockUser(other);
            busy = timed(() -> postReply(partner, rootId, "답글").andReturn());
        }

        assertBusy(busy);
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    void users_행을_다른_연결이_쥐고_있으면_수정도_3초_뒤_503이고_본문은_그대로다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lockUser(other);
            busy = timed(() -> putComment(partner, id, "고침").andReturn());
        }

        assertBusy(busy);
        assertThat(bodyOf(id)).isEqualTo("처음");
    }

    @Test
    void 댓글_행을_다른_연결이_쥐고_있으면_수정은_3초_뒤_503이고_본문은_그대로다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lockComment(other, id);
            busy = timed(() -> putComment(partner, id, "고침").andReturn());
        }

        assertBusy(busy);
        assertThat(bodyOf(id)).isEqualTo("처음");
    }

    @Test
    void 댓글_행을_다른_연결이_쥐고_있으면_삭제는_3초_뒤_503이고_댓글은_그대로다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        Timed busy;
        try (Connection other = dataSource.getConnection()) {
            lockComment(other, id);
            busy = timed(() -> deleteComment(partner, id).andReturn());
        }

        assertBusy(busy);
        assertThat(bodyOf(id)).isEqualTo("처음");
        deleteComment(partner, id).andExpect(status().isNoContent());
    }

    @Test
    void 숨은_행사의_댓글_행을_다른_연결이_쥐고_있어도_수정은_기다리지_않고_404다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String id = createdId(postComment(partner, eventId, "처음"));
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?::uuid", eventId);
        Timed hidden;
        try (Connection other = dataSource.getConnection()) {
            lockComment(other, id);
            hidden = timed(() -> putComment(partner, id, "고침").andReturn());
        }

        assertRejectedWithoutWaiting(hidden, 404, "COMMENT_NOT_FOUND");
        assertThat(bodyOf(id)).isEqualTo("처음");
    }

    @Test
    void 남의_댓글_행을_다른_연결이_쥐고_있어도_수정은_기다리지_않고_403이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        Timed denied;
        try (Connection lock = dataSource.getConnection()) {
            lockComment(lock, id);
            denied = timed(() -> putComment(other, id, "고침").andReturn());
        }

        assertRejectedWithoutWaiting(denied, 403, "ACCESS_DENIED");
        assertThat(bodyOf(id)).isEqualTo("처음");
    }

    private static final String DELETE_SQL = "UPDATE event_comments SET body = NULL, edited_at = NULL,"
            + " deleted_at = '2026-10-18 02:00:00+00' WHERE id = ?::uuid";

    @Test
    void 삭제가_커밋되지_않은_동안_온_수정은_기다리고_커밋_뒤_404이며_본문은_NULL로_남는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(other, DELETE_SQL, id);

            Future<MvcResult> edit =
                    executor.submit(() -> putComment(partner, id, "고침").andReturn());
            awaitBlockedBackend("event_comments");
            assertThat(edit.isDone()).as("삭제가 끝나기 전에는 수정이 끝나지 않는다").isFalse();
            other.commit();

            assertThat(edit.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(404);
        }
        Map<String, Object> row =
                jdbcTemplate.queryForMap("SELECT body, deleted_at FROM event_comments WHERE id = ?::uuid", id);
        assertThat(row.get("body")).as("지운 댓글은 본문을 다시 얻지 않는다").isNull();
        assertThat(row.get("deleted_at")).isNotNull();
    }

    @Test
    void 같은_댓글을_동시에_수정하면_나중에_저장한_본문이_남는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(
                    other,
                    "UPDATE event_comments SET body = '먼저', edited_at = '2026-10-18 01:00:00+00' WHERE id = ?::uuid",
                    id);

            Future<MvcResult> edit =
                    executor.submit(() -> putComment(partner, id, "나중").andReturn());
            awaitBlockedBackend("event_comments");
            other.commit();

            assertThat(edit.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        }
        assertThat(bodyOf(id)).isEqualTo("나중");
    }

    @Test
    void 같은_본문의_수정이_커밋되지_않은_동안_온_수정은_200이고_먼저_저장한_수정_시각이_남는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        MvcResult result;
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(
                    other,
                    "UPDATE event_comments SET body = '고침', edited_at = '2026-10-18 00:30:00+00' WHERE id = ?::uuid",
                    id);

            Future<MvcResult> edit =
                    executor.submit(() -> putComment(partner, id, "고침").andReturn());
            awaitBlockedBackend("event_comments");
            other.commit();

            result = edit.get(5, TimeUnit.SECONDS);
        }
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(objectMapper
                        .readTree(result.getResponse().getContentAsString())
                        .get("editedAt")
                        .asString())
                .isEqualTo("2026-10-18T09:30:00+09:00");
        Object editedAt = jdbcTemplate
                .queryForMap("SELECT edited_at FROM event_comments WHERE id = ?::uuid", id)
                .get("edited_at");
        assertThat(((Timestamp) editedAt).toInstant()).isEqualTo(Instant.parse("2026-10-18T00:30:00Z"));
    }

    @Test
    void 부모_댓글의_수정이_댓글_행을_잠근_동안에도_답글_쓰기는_201이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String rootId = createdId(postComment(partner, publicEventId(), "처음"));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        // 수정은 댓글 행을 잠그고 고친 뒤 작성자 이름을 읽는다. 첫 호출(수정)만 거기서 멈춘다.
        // 행사 담당자의 쓰기 자격 확인은 아티스트 프로필을 읽지 않아, 이 호출은 잠금 뒤에만 온다
        doAnswer(invocation -> {
                    Object names = invocation.callRealMethod();
                    if (first.getAndSet(false)) {
                        locked.countDown();
                        assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
                    }
                    return names;
                })
                .when(artistProfileReader)
                .findByArtistIds(any());

        Future<MvcResult> edit =
                executor.submit(() -> putComment(partner, rootId, "고침").andReturn());
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
        // 수정이 댓글 행을 쥔 자리에서 멈췄는지 먼저 확인한다. 아니면 아래 201은 아무것도 보이지 않는다
        try (Connection probe = dataSource.getConnection()) {
            probe.setAutoCommit(false);
            assertThatThrownBy(() ->
                            update(probe, "SELECT id FROM event_comments WHERE id = ?::uuid FOR UPDATE NOWAIT", rootId))
                    .isInstanceOfSatisfying(
                            SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("55P03"));
            probe.rollback();
        }
        Timed reply = timed(() -> postReply(partner, rootId, "답글").andReturn());
        resume.countDown();

        assertThat(reply.result().getResponse().getStatus()).isEqualTo(201);
        assertThat(edit.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void 수정이_커밋되지_않은_동안_온_삭제는_기다리고_커밋_뒤_204이며_본문이_지워진다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(
                    other,
                    "UPDATE event_comments SET body = '고침', edited_at = '2026-10-18 01:00:00+00' WHERE id = ?::uuid",
                    id);

            Future<MvcResult> delete =
                    executor.submit(() -> deleteComment(partner, id).andReturn());
            awaitBlockedBackend("UPDATE event_comments");
            other.commit();

            assertThat(delete.get(5, TimeUnit.SECONDS).getResponse().getStatus())
                    .isEqualTo(204);
        }
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT body, edited_at, deleted_at FROM event_comments WHERE id = ?::uuid", id);
        assertThat(row.get("body")).isNull();
        assertThat(row.get("edited_at")).isNull();
        assertThat(row.get("deleted_at")).isNotNull();
    }

    @Test
    void 같은_댓글을_동시에_두_번_지워도_둘_다_204이고_먼저_지운_시각이_남는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String id = createdId(postComment(partner, publicEventId(), "처음"));
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            update(other, DELETE_SQL, id);

            Future<MvcResult> delete =
                    executor.submit(() -> deleteComment(partner, id).andReturn());
            awaitBlockedBackend("UPDATE event_comments");
            other.commit();

            assertThat(delete.get(5, TimeUnit.SECONDS).getResponse().getStatus())
                    .isEqualTo(204);
        }
        Object deletedAt = jdbcTemplate
                .queryForMap("SELECT deleted_at FROM event_comments WHERE id = ?::uuid", id)
                .get("deleted_at");
        assertThat(((Timestamp) deletedAt).toInstant()).isEqualTo(Instant.parse("2026-10-18T02:00:00Z"));
    }

    @Test
    void 수정과_삭제가_같이_와도_삭제가_이기고_수정은_200_또는_404다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        for (int round = 0; round < 20; round++) {
            String id = createdId(postComment(partner, eventId, "처음"));
            CyclicBarrier start = new CyclicBarrier(2);
            Future<MvcResult> edit = executor.submit(() -> {
                start.await();
                return putComment(partner, id, "고침").andReturn();
            });
            Future<MvcResult> delete = executor.submit(() -> {
                start.await();
                return deleteComment(partner, id).andReturn();
            });

            assertThat(delete.get(10, TimeUnit.SECONDS).getResponse().getStatus())
                    .isEqualTo(204);
            assertThat(edit.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isIn(200, 404);
            Map<String, Object> row =
                    jdbcTemplate.queryForMap("SELECT body, deleted_at FROM event_comments WHERE id = ?::uuid", id);
            assertThat(row.get("body")).as("%d번째: 지운 댓글의 본문", round).isNull();
            assertThat(row.get("deleted_at")).as("%d번째: 지운 시각", round).isNotNull();
        }
    }

    private record Timed(MvcResult result, long millis) {}

    private Callable<MvcResult> postCommentCall(String eventId, String body) {
        return () -> postComment(partner, eventId, body).andReturn();
    }

    /** 요청 하나를 다른 스레드에서 돌리고 걸린 시간을 잰다. 잠금 상한이 없으면 10초 뒤 시간 초과로 실패한다. */
    private Timed timed(Callable<MvcResult> call) throws Exception {
        long start = System.nanoTime();
        MvcResult result = executor.submit(call).get(10, TimeUnit.SECONDS);
        return new Timed(result, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    private void assertBusy(Timed busy) throws Exception {
        MvcResult result = busy.result();
        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(objectMapper
                        .readTree(result.getResponse().getContentAsString())
                        .get("code")
                        .asString())
                .isEqualTo("COMMENT_BUSY");
        assertThat(result.getResponse().getHeader("Retry-After")).isNull();
        assertThat(busy.millis()).as("잠금 하나를 약 3초 기다린다").isBetween(2_500L, 6_000L);
    }

    private void assertRejectedWithoutWaiting(Timed rejected, int status, String code) throws Exception {
        MvcResult result = rejected.result();
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(objectMapper
                        .readTree(result.getResponse().getContentAsString())
                        .get("code")
                        .asString())
                .isEqualTo(code);
        assertThat(rejected.millis()).as("잠금 상한(3초)을 기다리지 않는다").isLessThan(2_500L);
    }

    private void lockUser(Connection other) throws SQLException {
        other.setAutoCommit(false);
        update(
                other,
                "SELECT id FROM users WHERE id = ?::uuid FOR UPDATE",
                partner.getId().toString());
    }

    private void lockComment(Connection other, String id) throws SQLException {
        other.setAutoCommit(false);
        update(other, "SELECT id FROM event_comments WHERE id = ?::uuid FOR UPDATE", id);
    }

    private String bodyOf(String id) {
        Map<String, Object> row =
                jdbcTemplate.queryForMap("SELECT body, deleted_at FROM event_comments WHERE id = ?::uuid", id);
        assertThat(row.get("deleted_at")).as("지우지 않은 댓글").isNull();
        return (String) row.get("body");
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
