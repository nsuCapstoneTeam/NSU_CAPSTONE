package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 17 §5.1 "지운 링크 기록"과 §9 "지운 링크 기록". 링크가 어떤 경로로 지워져도 그 {@code id}와 지운 시각이 남는다(ADR external_links/01 15번). */
class PerformanceVideoLinkDeletionRecordIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final long WAIT_SECONDS = 10;

    @Autowired
    DataSource dataSource;

    @Autowired
    PerformanceVideoLinkRepository repository;

    @Autowired
    PerformanceVideoLinkService service;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    /** 스레드가 끝난 뒤에 부모 클래스의 정리가 돌게 한다. */
    @AfterEach
    void stopThreads() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void API로_지운_링크는_id와_지운_시각이_기록된다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");

        deleteLink(artist, id).andExpect(status().isNoContent());

        assertThat(recordedDeletions(UUID.fromString(id))).isOne();
    }

    @Test
    void 사고로_행이_사라진_뒤_API로_지운_링크도_기록된다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");
        jdbcTemplate.execute("TRUNCATE performance_video_links");

        deleteLink(artist, id).andExpect(status().isNoContent());

        assertThat(recordedDeletions(UUID.fromString(id))).isOne();
    }

    @Test
    void 없는_ID의_API_삭제는_기록되고_남아_있는_다른_아티스트의_링크는_기록되지_않고_남는다() throws Exception {
        User other = newUser(UserRole.ARTIST, "deletion-other@example.com");
        UUID othersLink = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "남의 영상");
        UUID missing = UUID.randomUUID();

        deleteLink(artist, othersLink.toString()).andExpect(status().isNoContent());
        deleteLink(artist, missing.toString()).andExpect(status().isNoContent());

        assertThat(recordedDeletions(othersLink)).as("남의 링크 기록").isZero();
        assertThat(linkRows(other)).as("남의 링크").isOne();
        assertThat(recordedDeletions(missing)).as("없는 ID 기록").isOne();
    }

    @Test
    void 탈퇴한_아티스트의_유효한_토큰으로_없는_링크를_지우면_401이고_기록은_남지_않는다() throws Exception {
        UUID missing = UUID.randomUUID();
        changeStatus(artist, "WITHDRAWN");

        deleteLink(artist, missing.toString()).andExpect(status().isUnauthorized());

        assertThat(recordedDeletions(missing)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .as("탈퇴한 아티스트의 기록")
                .isZero();
    }

    @Test
    void 인증을_통과한_뒤_탈퇴한_아티스트의_없는_링크_삭제는_예외_없이_끝나고_기록이_없으며_활성_아티스트는_기록된다() {
        UUID missing = UUID.randomUUID();
        service.delete(artist.getId(), missing);
        assertThat(recordedDeletions(missing)).as("활성 아티스트의 0행 삭제 기록(대조)").isOne();

        User withdrawn = newUser(UserRole.ARTIST, "deletion-withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");
        UUID withdrawnMissing = UUID.randomUUID();

        service.delete(withdrawn.getId(), withdrawnMissing);

        assertThat(recordedDeletions(withdrawnMissing)).as("탈퇴한 아티스트의 0행 삭제 기록").isZero();
    }

    @Test
    void 정지한_아티스트의_없는_링크_삭제는_기록된다() throws Exception {
        UUID missing = UUID.randomUUID();
        changeStatus(artist, "SUSPENDED");

        deleteLink(artist, missing.toString()).andExpect(status().isNoContent());

        assertThat(recordedDeletions(missing)).isOne();
    }

    @Test
    void 삭제가_users_행을_잡은_동안_탈퇴는_기다리고_삭제가_커밋되면_탈퇴_트리거가_그_기록을_지운다() throws Exception {
        UUID missing = UUID.randomUUID();
        AtomicReference<Future<?>> withdrawal = new AtomicReference<>();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            repository.delete(artist.getId(), missing);
            withdrawal.set(executor.submit(() -> changeStatus(artist, "WITHDRAWN")));
            awaitLockWait("UPDATE users", withdrawal.get());
            assertThat(withdrawal.get()).as("삭제가 커밋되기 전의 탈퇴").isNotDone();
        });

        withdrawal.get().get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(recordedDeletions(missing)).as("탈퇴 뒤 기록").isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, artist.getId()))
                .isEqualTo("WITHDRAWN");
    }

    /** 트랜잭션 안에서는 pg_stat_activity가 첫 조회 때의 모습으로 굳기 때문에, 탈퇴가 늦게 시작해도 잠금 대기를 보아야 한다. */
    @Test
    void 트랜잭션_안에서_기다려도_첫_조회_뒤에_시작한_탈퇴의_잠금_대기를_본다() throws Exception {
        UUID missing = UUID.randomUUID();
        AtomicReference<Future<?>> withdrawal = new AtomicReference<>();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            repository.delete(artist.getId(), missing);
            withdrawal.set(executor.submit(() -> {
                sleepQuietly(1_000);
                changeStatus(artist, "WITHDRAWN");
            }));
            awaitLockWait("UPDATE users", withdrawal.get());
        });

        withdrawal.get().get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void 잠금을_기다리기_전에_작업이_예외로_끝나면_그_예외를_원인으로_붙여_바로_실패한다() {
        Future<?> failed = executor.submit(() -> {
            throw new IllegalStateException("연결을 얻지 못했다");
        });

        long startedAt = System.nanoTime();
        assertThatThrownBy(() -> awaitLockWait("UPDATE users", failed))
                .isInstanceOf(AssertionError.class)
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("연결을 얻지 못했다");
        assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startedAt))
                .as("대기 한도를 다 기다리지 않는다")
                .isLessThan(WAIT_SECONDS);
    }

    @Test
    void 지울_링크가_있어도_삭제는_링크_행을_잡기_전에_users_행의_잠금을_기다린다() throws Exception {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        try (Connection holder = dataSource.getConnection();
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute("SELECT 1 FROM users WHERE id = '" + artist.getId() + "' FOR NO KEY UPDATE");
            Future<?> delete = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> repository.delete(artist.getId(), link)));

            awaitLockWait("FOR SHARE", delete);

            assertThat(jdbcTemplate.queryForList(
                            "SELECT id FROM performance_video_links WHERE id = ? FOR UPDATE SKIP LOCKED",
                            UUID.class,
                            link))
                    .as("기다리는 동안 삭제가 링크 행을 잡지 않았다")
                    .containsExactly(link);
            holder.commit();
            delete.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 탈퇴가_users_행을_잡은_동안_삭제는_기다리고_탈퇴가_커밋되면_기록하지_않는다() throws Exception {
        UUID missing = UUID.randomUUID();

        try (Connection withdrawal = dataSource.getConnection();
                Statement statement = withdrawal.createStatement()) {
            withdrawal.setAutoCommit(false);
            statement.executeUpdate("UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'");
            Future<?> delete = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> repository.delete(artist.getId(), missing)));
            awaitLockWait("FOR SHARE", delete);
            assertThat(delete).as("탈퇴가 커밋되기 전의 삭제").isNotDone();
            withdrawal.commit();
            delete.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(recordedDeletions(missing)).isZero();
    }

    @Test
    void 탈퇴_트리거가_지운_링크의_기록은_탈퇴_함수가_바로_지운다() {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        changeStatus(artist, "WITHDRAWN");

        assertThat(recordedDeletions(link)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .as("플랫폼·영상 ID가 든 기록까지 그 아티스트의 기록 전부")
                .isZero();
    }

    @Test
    void 운영자_SQL로_지운_링크도_기록된다() {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", link);

        assertThat(recordedDeletions(link)).isOne();
    }

    @Test
    void 같은_이름의_임시_표가_있는_연결에서_지워도_실제_기록_표에_남는다() throws Exception {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute(
                        "CREATE TEMP TABLE performance_video_link_deletions (id uuid, deleted_at timestamptz)");

                statement.executeUpdate("DELETE FROM public.performance_video_links WHERE id = '" + link + "'");

                try (ResultSet rows =
                        statement.executeQuery("SELECT count(*) FROM pg_temp.performance_video_link_deletions")) {
                    rows.next();
                    assertThat(rows.getLong(1)).as("임시 표").isZero();
                }
            } finally {
                statement.execute("DROP TABLE IF EXISTS pg_temp.performance_video_link_deletions");
            }
        }

        assertThat(recordedDeletions(link)).as("실제 표").isOne();
    }

    @Test
    void 링크를_지우면_35일보다_오래된_기록은_지워지고_35일_안의_기록은_남는다() {
        UUID old = UUID.randomUUID();
        UUID recent = UUID.randomUUID();
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - interval '36 days')",
                old,
                artist.getId());
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - interval '34 days')",
                recent,
                artist.getId());
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", link);

        assertThat(recordCount(old)).as("36일 전 기록").isZero();
        assertThat(recordCount(recent)).as("34일 전 기록").isOne();
    }

    @Test
    void 없는_ID를_API로_지워도_35일보다_오래된_기록은_지워지고_35일_안의_기록은_남는다() throws Exception {
        UUID old = UUID.randomUUID();
        UUID recent = UUID.randomUUID();
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - interval '36 days')",
                old,
                artist.getId());
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - interval '34 days')",
                recent,
                artist.getId());

        deleteLink(artist, UUID.randomUUID().toString()).andExpect(status().isNoContent());

        assertThat(recordCount(old)).as("36일 전 기록").isZero();
        assertThat(recordCount(recent)).as("34일 전 기록").isOne();
    }

    @Test
    void API로_지운_링크의_기록에는_플랫폼과_영상_ID가_남고_제목은_남지_않는다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");

        deleteLink(artist, id).andExpect(status().isNoContent());

        assertThat(recordedVideo(UUID.fromString(id))).isEqualTo("YOUTUBE/" + YOUTUBE_ID);
    }

    @Test
    void 행이_없는_id의_API_삭제는_플랫폼과_영상_ID가_둘_다_NULL인_기록을_남긴다() throws Exception {
        UUID missing = UUID.randomUUID();

        deleteLink(artist, missing.toString()).andExpect(status().isNoContent());

        assertThat(recordedVideo(missing)).isEqualTo("null/null");
    }

    @Test
    void 같은_id를_다시_지우면_지운_시각만_바뀌고_먼저_남은_플랫폼과_영상_ID는_그대로다() throws Exception {
        String id = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "축제");
        deleteLink(artist, id).andExpect(status().isNoContent());
        jdbcTemplate.update(
                "UPDATE performance_video_link_deletions SET deleted_at = now() - interval '1 day' WHERE id = ?",
                UUID.fromString(id));

        deleteLink(artist, id).andExpect(status().isNoContent());

        assertThat(recordedVideo(UUID.fromString(id))).isEqualTo("YOUTUBE/" + YOUTUBE_ID);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at > now() - interval '1 hour' FROM performance_video_link_deletions WHERE id = ?",
                        Boolean.class,
                        UUID.fromString(id)))
                .isTrue();
    }

    /** 먼저 시작한 트랜잭션의 now()가 다른 연결이 나중에 커밋한 같은 기록의 시각보다 이르다. 그래도 지운 시각은 뒤로 물러나지 않는다. */
    @Test
    void 먼저_시작한_삭제_트랜잭션이_나중_시각의_같은_기록_뒤에_0행_삭제를_기록해도_지운_시각은_늦은_쪽이_남는다() throws Exception {
        UUID missing = UUID.randomUUID();
        AtomicReference<java.time.OffsetDateTime> later = new AtomicReference<>();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.queryForObject("SELECT now()", java.time.OffsetDateTime.class);
            try (Connection other = dataSource.getConnection();
                    Statement statement = other.createStatement();
                    ResultSet inserted = statement.executeQuery(
                            "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at) VALUES ('"
                                    + missing + "', '" + artist.getId() + "', clock_timestamp() + interval '1 second')"
                                    + " RETURNING deleted_at")) {
                inserted.next();
                later.set(inserted.getObject(1, java.time.OffsetDateTime.class));
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
            repository.delete(artist.getId(), missing);
        });

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?",
                        java.time.OffsetDateTime.class,
                        missing))
                .as("지운 시각")
                .isEqualTo(later.get());
    }

    @Test
    void 운영자_SQL로_지운_Vimeo_링크의_기록에도_플랫폼과_영상_ID가_남는다() {
        UUID link = insertRow(artist, "VIMEO", "76979871", null, "영상");

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", link);

        assertThat(recordedVideo(link)).isEqualTo("VIMEO/76979871");
    }

    @Test
    void 기록_표에는_id와_소유_아티스트와_플랫폼과_영상_ID와_등록_번호와_지운_시각_여섯_칸만_있고_제목_칸은_없다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT column_name FROM information_schema.columns"
                                + " WHERE table_schema = 'public' AND table_name = 'performance_video_link_deletions'",
                        String.class))
                .containsExactlyInAnyOrder("id", "artist_id", "platform", "video_id", "link_seq", "deleted_at");
    }

    @Test
    void 기록_표의_플랫폼과_영상_ID_칸은_TEXT이고_NULL을_받는다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT column_name || ':' || data_type || ':' || is_nullable FROM information_schema.columns"
                                + " WHERE table_schema = 'public' AND table_name = 'performance_video_link_deletions'"
                                + " AND column_name IN ('platform', 'video_id')",
                        String.class))
                .containsExactlyInAnyOrder("platform:text:YES", "video_id:text:YES");
    }

    @Test
    void 기록_표는_플랫폼과_영상_ID와_등록_번호가_셋_다_있거나_셋_다_없어야_한다() {
        assertThat(sqlStateOfInsert("'YOUTUBE', NULL, NULL")).as("플랫폼만").isEqualTo("23514");
        assertThat(sqlStateOfInsert("NULL, 'dQw4w9WgXcQ', NULL")).as("영상 ID만").isEqualTo("23514");
        assertThat(sqlStateOfInsert("NULL, NULL, 5")).as("등록 번호만").isEqualTo("23514");
        assertThat(sqlStateOfInsert("NULL, NULL, NULL")).as("셋 다 없음").isNull();
        assertThat(sqlStateOfInsert("'YOUTUBE', 'dQw4w9WgXcQ', 5")).as("셋 다 있음").isNull();
    }

    @Test
    void 기록_표의_기본키는_id와_artist_id_두_칸이고_외래키는_없다() {
        assertThat(jdbcTemplate.queryForList("""
                        SELECT a.attname FROM pg_index i
                        JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey)
                        WHERE i.indrelid = 'public.performance_video_link_deletions'::regclass AND i.indisprimary""", String.class)).containsExactlyInAnyOrder("id", "artist_id");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_constraint WHERE conrelid = 'public.performance_video_link_deletions'::regclass"
                                + " AND contype = 'f'",
                        Long.class))
                .isZero();
    }

    @Test
    void 링크를_지우면_기록에_소유_아티스트가_남는다() {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", link);

        assertThat(jdbcTemplate.queryForList(
                        "SELECT artist_id FROM performance_video_link_deletions WHERE id = ?", UUID.class, link))
                .containsExactly(artist.getId());
    }

    @Test
    void 링크를_지우면_기록에_그_링크의_등록_번호가_남는다() {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");
        Long seq =
                jdbcTemplate.queryForObject("SELECT seq FROM performance_video_links WHERE id = ?", Long.class, link);

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", link);

        assertThat(jdbcTemplate.queryForList(
                        "SELECT link_seq FROM performance_video_link_deletions WHERE id = ?", Long.class, link))
                .containsExactly(seq);
    }

    @Test
    void 앱의_0행_삭제_기록에는_등록_번호가_없다() throws Exception {
        UUID missing = UUID.randomUUID();

        deleteLink(artist, missing.toString()).andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForList(
                        "SELECT link_seq FROM performance_video_link_deletions WHERE id = ?", Long.class, missing))
                .containsExactly((Long) null);
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 다른 연결이 이 조각이 든 문장으로 잠금을 기다릴 때까지 기다린다. */
    private void awaitLockWait(String queryFragment, Future<?> blocked) {
        for (int attempt = 0; attempt < 100; attempt++) {
            jdbcTemplate.queryForList("SELECT pg_stat_clear_snapshot()");
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            if (blocked.isDone()) {
                throw blockedEndedWithoutWaiting(queryFragment, blocked);
            }
            sleepQuietly(100);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    /** 잠금을 기다리지 않고 끝난 작업이 예외로 끝났으면 그 예외를 원인으로 붙인다. */
    private static AssertionError blockedEndedWithoutWaiting(String queryFragment, Future<?> blocked) {
        try {
            blocked.get();
        } catch (ExecutionException e) {
            return new AssertionError("잠금을 기다리기 전에 작업이 예외로 끝났다: " + queryFragment, e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return new AssertionError("잠금을 기다리지 않고 작업이 끝났다: " + queryFragment);
    }

    /** 기록 표에 platform, video_id 값을 넣어 보고 실패한 SQLSTATE를 돌려준다(성공이면 null). */
    private String sqlStateOfInsert(String platformAndVideoId) {
        try {
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_deletions (id, artist_id, platform, video_id, link_seq, deleted_at)"
                            + " VALUES ('" + UUID.randomUUID() + "', '" + artist.getId() + "', " + platformAndVideoId
                            + ", now())");
            return null;
        } catch (org.springframework.dao.DataAccessException e) {
            return ((java.sql.SQLException) org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e))
                    .getSQLState();
        }
    }

    @Test
    void 만료_기록_정리는_기록_표의_INSERT_UPDATE_뒤_커밋_때_도는_지연_제약_트리거이고_기록_함수에는_정리_문장이_없다() {
        assertThat(jdbcTemplate.queryForList("""
                        SELECT c.relname || ' ' || t.tgname
                               || ' ' || CASE WHEN t.tgtype & 2 <> 0 THEN 'BEFORE' ELSE 'AFTER' END
                               || ' ' || concat_ws('+',
                                      CASE WHEN t.tgtype & 4 <> 0 THEN 'INSERT' END,
                                      CASE WHEN t.tgtype & 16 <> 0 THEN 'UPDATE' END,
                                      CASE WHEN t.tgtype & 8 <> 0 THEN 'DELETE' END)
                               || ' constraint=' || (t.tgconstraint <> 0)
                               || ' deferrable=' || t.tgdeferrable
                               || ' initdeferred=' || t.tginitdeferred
                        FROM pg_trigger t
                        JOIN pg_class c ON c.oid = t.tgrelid
                        JOIN pg_proc p ON p.oid = t.tgfoid
                        WHERE p.proname = 'performance_video_links_cleanup_deletions'""", String.class))
                .containsExactly("performance_video_link_deletions trg_performance_video_link_deletions_cleanup"
                        + " AFTER INSERT+UPDATE constraint=true deferrable=true initdeferred=true");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT prosrc FROM pg_proc WHERE proname = 'performance_video_links_record_deletion'",
                        String.class))
                .doesNotContain("SKIP LOCKED")
                .doesNotContain("DELETE FROM");
    }

    @Test
    void 링크를_지운_트랜잭션_도중에는_만료_기록이_남아_있고_커밋_뒤에_지워진다() throws Exception {
        UUID expired = insertExpiredRecord(36);
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("DELETE FROM performance_video_links WHERE id = '" + link + "'");

            try (ResultSet rows = statement.executeQuery(
                    "SELECT count(*) FROM performance_video_link_deletions WHERE id = '" + expired + "'")) {
                rows.next();
                assertThat(rows.getLong(1)).as("같은 트랜잭션 안에서 본 만료 기록").isOne();
            }

            connection.commit();
        }

        assertThat(recordCount(expired)).as("커밋 뒤 만료 기록").isZero();
        assertThat(recordedDeletions(link)).as("지운 링크 기록").isOne();
    }

    @Test
    void 없는_ID의_API_삭제_트랜잭션_도중에도_만료_기록은_남아_있고_커밋_뒤에_지워진다() {
        UUID expired = insertExpiredRecord(36);
        UUID missing = UUID.randomUUID();
        AtomicReference<Long> insideTransaction = new AtomicReference<>();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            repository.delete(artist.getId(), missing);
            insideTransaction.set(recordCount(expired));
        });

        assertThat(insideTransaction.get()).as("커밋 전 만료 기록").isOne();
        assertThat(recordCount(expired)).as("커밋 뒤 만료 기록").isZero();
        assertThat(recordedDeletions(missing)).as("지운 링크 기록").isOne();
    }

    @Test
    void 기록_표에_deleted_at_색인이_있다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public'"
                                + " AND tablename = 'performance_video_link_deletions'",
                        String.class))
                .anySatisfy(definition -> assertThat(definition).contains("(deleted_at)"));
    }

    @Test
    void 다른_연결이_만료_기록의_시각을_바꾼_채_커밋하지_않았어도_삭제는_기다리지_않고_커밋된다() throws Exception {
        UUID expired = insertExpiredRecord(36);
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        try (Connection redeleting = dataSource.getConnection()) {
            redeleting.setAutoCommit(false);
            touchRecord(redeleting, expired);

            deleteLinkWithLockTimeout(link, "1s");

            assertThat(linkRows(artist)).as("삭제된 링크").isZero();
            assertThat(recordedDeletions(link)).as("삭제 기록").isOne();
            redeleting.commit();
        }
        assertThat(recordCount(expired)).as("시각이 바뀐 기록").isOne();
    }

    @Test
    void 없는_ID의_API_삭제도_다른_연결이_만료_기록의_시각을_바꾼_채여도_기다리지_않고_커밋된다() throws Exception {
        UUID expired = insertExpiredRecord(36);
        UUID missing = UUID.randomUUID();

        try (Connection redeleting = dataSource.getConnection()) {
            redeleting.setAutoCommit(false);
            touchRecord(redeleting, expired);

            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbcTemplate.execute("SET LOCAL lock_timeout = '1s'");
                repository.delete(artist.getId(), missing);
            });

            assertThat(recordedDeletions(missing)).as("삭제 기록").isOne();
            redeleting.commit();
        }
    }

    @Test
    void 두_연결이_각자_만료_기록의_시각을_바꾼_뒤_다른_링크를_지워도_교착_없이_둘_다_커밋된다() throws Exception {
        UUID expiredOne = insertExpiredRecord(36);
        UUID expiredTwo = insertExpiredRecord(37);
        UUID linkOne = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상 하나");
        UUID linkTwo = insertRow(artist, "YOUTUBE", "AAAAAAAAA02", null, "영상 둘");
        CountDownLatch bothTouched = new CountDownLatch(2);

        Future<?> one = executor.submit(() -> touchThenDelete(expiredOne, linkOne, bothTouched));
        Future<?> two = executor.submit(() -> touchThenDelete(expiredTwo, linkTwo, bothTouched));

        one.get(WAIT_SECONDS, TimeUnit.SECONDS);
        two.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 만료_기록이_100개를_넘으면_한_번의_삭제는_100개만_지우고_나머지는_다음_삭제가_지우며_35일_안의_기록은_남는다() {
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " SELECT gen_random_uuid(), ?, now() - interval '40 days' - n * interval '1 second'"
                        + " FROM generate_series(1, 150) AS n",
                artist.getId());
        UUID recent = UUID.randomUUID();
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - interval '34 days')",
                recent,
                artist.getId());
        UUID first = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상 하나");
        UUID second = insertRow(artist, "YOUTUBE", "AAAAAAAAA02", null, "영상 둘");

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", first);
        assertThat(expiredRecords()).as("첫 삭제 뒤 남은 만료 기록").isEqualTo(50);

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", second);
        assertThat(expiredRecords()).as("둘째 삭제 뒤 남은 만료 기록").isZero();
        assertThat(recordCount(recent)).as("35일 안의 기록").isOne();
    }

    @Test
    void 없는_ID의_API_삭제도_만료_기록을_100개까지만_지운다() throws Exception {
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " SELECT gen_random_uuid(), ?, now() - interval '40 days' - n * interval '1 second'"
                        + " FROM generate_series(1, 150) AS n",
                artist.getId());

        deleteLink(artist, UUID.randomUUID().toString()).andExpect(status().isNoContent());
        assertThat(expiredRecords()).as("첫 삭제 뒤 남은 만료 기록").isEqualTo(50);

        deleteLink(artist, UUID.randomUUID().toString()).andExpect(status().isNoContent());
        assertThat(expiredRecords()).as("둘째 삭제 뒤 남은 만료 기록").isZero();
    }

    /** 정리 트리거가 커밋 때 바로 지우지 않게, 트리거를 끈 트랜잭션에서 만료 기록을 넣는다. */
    private void insertWithoutTriggers(String sql, Object... args) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(sql, args);
        });
    }

    @Test
    void 링크가_남은_두_아티스트가_서로의_만료_기록이_섞인_채_엇갈려_탈퇴해도_교착_없이_둘_다_커밋되고_기록이_모두_지워진다() throws Exception {
        User other = newUser(UserRole.ARTIST, "deletion-withdraw-other@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "남의 영상");
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " SELECT gen_random_uuid(), CASE WHEN n % 2 = 0 THEN CAST(? AS uuid) ELSE CAST(? AS uuid) END,"
                        + " now() - interval '40 days' - n * interval '1 second'"
                        + " FROM generate_series(1, 240) AS n",
                artist.getId(), other.getId());
        List<String> failures = new CopyOnWriteArrayList<>();

        try (Connection first = dataSource.getConnection();
                Statement firstStatement = first.createStatement()) {
            first.setAutoCommit(false);
            firstStatement.execute("SET LOCAL lock_timeout = '8s'");
            firstStatement.executeUpdate(
                    "DELETE FROM performance_video_links WHERE artist_id = '" + artist.getId() + "'");
            Future<?> second = executor.submit(() -> withdrawInOwnTransaction(other, failures));
            awaitLockWaitOrDone("UPDATE users", second);

            try {
                firstStatement.executeUpdate(
                        "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'");
                first.commit();
            } catch (java.sql.SQLException e) {
                failures.add("첫 연결 " + e.getSQLState());
                first.rollback();
            }
            second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(failures).as("교착이나 잠금 시간 초과로 실패한 연결").isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id IN (?, ?)",
                        Long.class,
                        artist.getId(),
                        other.getId()))
                .as("두 아티스트의 기록")
                .isZero();
    }

    private void withdrawInOwnTransaction(User user, List<String> failures) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL lock_timeout = '8s'");
                statement.executeUpdate("UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + user.getId() + "'");
                connection.commit();
            } catch (java.sql.SQLException e) {
                failures.add("둘째 연결 " + e.getSQLState());
                connection.rollback();
            }
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private UUID insertExpiredRecord(int daysAgo) {
        UUID id = UUID.randomUUID();
        insertWithoutTriggers(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - ? * interval '1 day')",
                id,
                artist.getId(),
                daysAgo);
        return id;
    }

    /** 같은 id·아티스트를 다시 지운 것처럼 기록의 시각을 바꾼다. 커밋하지 않으면 그 기록 행은 잠긴 채다. */
    private void touchRecord(Connection connection, UUID id) throws java.sql.SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE performance_video_link_deletions SET deleted_at = now()" + " WHERE id = '"
                    + id + "' AND artist_id = '" + artist.getId() + "'");
        }
    }

    private void deleteLinkWithLockTimeout(UUID link, String lockTimeout) throws java.sql.SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SET LOCAL lock_timeout = '" + lockTimeout + "'");
            statement.executeUpdate("DELETE FROM performance_video_links WHERE id = '" + link + "'");
            connection.commit();
        }
    }

    private void touchThenDelete(UUID expired, UUID link, CountDownLatch bothTouched) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SET LOCAL lock_timeout = '5s'");
            touchRecord(connection, expired);
            bothTouched.countDown();
            if (!bothTouched.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("상대 연결이 기록을 바꾸지 못했다");
            }
            statement.executeUpdate("DELETE FROM performance_video_links WHERE id = '" + link + "'");
            connection.commit();
        } catch (java.sql.SQLException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private long expiredRecords() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE deleted_at < now() - interval '35 days'",
                Long.class);
    }

    /** 기록의 "플랫폼/영상 ID"다. 두 칸이 NULL이면 "null"이다. */
    private String recordedVideo(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT coalesce(platform, 'null') || '/' || coalesce(video_id, 'null')"
                        + " FROM performance_video_link_deletions WHERE id = ?",
                String.class,
                id);
    }

    private long recordCount(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE id = ?", Long.class, id);
    }

    private long recordedDeletions(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE id = ? AND deleted_at IS NOT NULL",
                Long.class,
                id);
    }
}
