package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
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
    void 탈퇴한_아티스트의_유효한_토큰으로_없는_링크를_지워도_204이고_기록은_남지_않는다() throws Exception {
        UUID missing = UUID.randomUUID();
        changeStatus(artist, "WITHDRAWN");

        deleteLink(artist, missing.toString()).andExpect(status().isNoContent());

        assertThat(recordedDeletions(missing)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .as("탈퇴한 아티스트의 기록")
                .isZero();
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
            awaitLockWait("UPDATE users");
            assertThat(withdrawal.get()).as("삭제가 커밋되기 전의 탈퇴").isNotDone();
        });

        withdrawal.get().get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(recordedDeletions(missing)).as("탈퇴 뒤 기록").isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, artist.getId()))
                .isEqualTo("WITHDRAWN");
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
            awaitLockWait("FOR SHARE");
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
        jdbcTemplate.update(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - interval '36 days')",
                old,
                artist.getId());
        jdbcTemplate.update(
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
        jdbcTemplate.update(
                "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                        + " VALUES (?, ?, now() - interval '36 days')",
                old,
                artist.getId());
        jdbcTemplate.update(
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

    @Test
    void 운영자_SQL로_지운_Vimeo_링크의_기록에도_플랫폼과_영상_ID가_남는다() {
        UUID link = insertRow(artist, "VIMEO", "76979871", null, "영상");

        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", link);

        assertThat(recordedVideo(link)).isEqualTo("VIMEO/76979871");
    }

    @Test
    void 기록_표에는_id와_소유_아티스트와_플랫폼과_영상_ID와_지운_시각_다섯_칸만_있고_제목_칸은_없다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT column_name FROM information_schema.columns"
                                + " WHERE table_schema = 'public' AND table_name = 'performance_video_link_deletions'",
                        String.class))
                .containsExactlyInAnyOrder("id", "artist_id", "platform", "video_id", "deleted_at");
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
    void 기록_표는_플랫폼과_영상_ID가_둘_다_있거나_둘_다_없어야_한다() {
        assertThat(sqlStateOfInsert("'YOUTUBE', NULL")).as("플랫폼만").isEqualTo("23514");
        assertThat(sqlStateOfInsert("NULL, 'dQw4w9WgXcQ'")).as("영상 ID만").isEqualTo("23514");
        assertThat(sqlStateOfInsert("NULL, NULL")).as("둘 다 없음").isNull();
        assertThat(sqlStateOfInsert("'YOUTUBE', 'dQw4w9WgXcQ'")).as("둘 다 있음").isNull();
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

    /** 다른 연결이 이 조각이 든 문장으로 잠금을 기다릴 때까지 기다린다. */
    private void awaitLockWait(String queryFragment) {
        for (int attempt = 0; attempt < 100; attempt++) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    /** 기록 표에 platform, video_id 값을 넣어 보고 실패한 SQLSTATE를 돌려준다(성공이면 null). */
    private String sqlStateOfInsert(String platformAndVideoId) {
        try {
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_deletions (id, artist_id, platform, video_id, deleted_at)"
                            + " VALUES ('" + UUID.randomUUID() + "', '" + artist.getId() + "', " + platformAndVideoId
                            + ", now())");
            return null;
        } catch (org.springframework.dao.DataAccessException e) {
            return ((java.sql.SQLException) org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e))
                    .getSQLState();
        }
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
