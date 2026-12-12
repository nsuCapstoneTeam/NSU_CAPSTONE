package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;

/** 17 §5.1·§5.3과 §9 "탈퇴와 트리거"의 DB 장치(삽입 가드, 상한, 소유자 고정, 탈퇴 파기). 운영자 SQL처럼 앱을 거치지 않는다. */
class PerformanceVideoLinkTriggerIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    /** 이 표 말고도 users 탈퇴에 걸린 트리거. READ COMMITTED 검사를 이 표의 트리거 혼자 하는지 보려고 그 트랜잭션에서만 끈다. */
    private static final String OTHER_WITHDRAWAL_TRIGGERS = "trg_users_withdrawal_delete_artist_profile,"
            + " DISABLE TRIGGER trg_users_withdrawal_delete_audio_url_issuances,"
            + " DISABLE TRIGGER trg_users_erase_profile_image_on_withdrawal,"
            + " DISABLE TRIGGER trg_users_erase_saved_artists_on_withdrawal,"
            + " DISABLE TRIGGER trg_users_erase_evidence_verification_wishes_on_withdrawal,"
            + " DISABLE TRIGGER trg_users_erase_offers_on_withdrawal";

    @Autowired
    DataSource dataSource;

    @Test
    void 탈퇴하면_그_아티스트의_링크만_지워진다() {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "같은 영상");

        changeStatus(artist, "WITHDRAWN");

        assertThat(linkRows(artist)).isZero();
        assertThat(linkRows(other)).isOne();
    }

    /** 17 §9 "롤백": 앱이 롤백돼 있어도 표와 트리거는 남으므로, 앱 없이 `users` UPDATE만으로 링크가 지워져야 한다. */
    @Test
    void 앱_없이_users_UPDATE만으로_탈퇴하면_트리거가_링크를_지운다() {
        insertYoutubeRows(artist, 3);

        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", artist.getId());

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 탈퇴하면_그_아티스트를_대상으로_한_신고_처리_기록만_지워진다() {
        User other = newUser(UserRole.ARTIST, "takedown-other@example.com");
        String insert = "INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                + " VALUES ('YOUTUBE', ?, ?::uuid, now())";
        jdbcTemplate.update(insert, YOUTUBE_ID, artist.getId());
        jdbcTemplate.update(insert, YOUTUBE_ID, other.getId());
        jdbcTemplate.update(insert, YOUTUBE_ID, null);

        changeStatus(artist, "WITHDRAWN");

        assertThat(jdbcTemplate.queryForList(
                        "SELECT coalesce(artist_id::text, 'NULL') FROM performance_video_link_takedowns", String.class))
                .containsExactlyInAnyOrder(other.getId().toString(), "NULL");
    }

    @Test
    void 탈퇴하면_그_아티스트의_지운_링크_기록이_남지_않고_다른_아티스트_기록은_남는다() {
        User other = newUser(UserRole.ARTIST, "deletion-other@example.com");
        UUID earlier = UUID.randomUUID();
        UUID othersEarlier = UUID.randomUUID();
        String insert = "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at) VALUES (?, ?, now())";
        jdbcTemplate.update(insert, earlier, artist.getId());
        jdbcTemplate.update(insert, othersEarlier, other.getId());
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "탈퇴로 지워질 영상");

        changeStatus(artist, "WITHDRAWN");

        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM performance_video_link_deletions WHERE artist_id IN (?, ?)",
                        UUID.class,
                        artist.getId(),
                        other.getId()))
                .containsExactly(othersEarlier);
    }

    @Test
    void 정지하면_링크가_그대로다() {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");

        changeStatus(artist, "SUSPENDED");

        assertThat(linkRows(artist)).isOne();
    }

    @Test
    void READ_COMMITTED가_아닌_트랜잭션의_탈퇴는_예외이고_상태와_링크가_그대로다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE users DISABLE TRIGGER " + OTHER_WITHDRAWAL_TRIGGERS);
                assertThatThrownBy(() -> statement.executeUpdate(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED")
                        .hasMessageContaining("공연 영상 링크 파기");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(linkRows(artist)).isOne();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, artist.getId()))
                .isEqualTo("ACTIVE");
    }

    @Test
    void 같은_이름의_임시_표가_있는_연결에서_탈퇴해도_실제_표에서_지운다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("CREATE TEMP TABLE performance_video_links (artist_id uuid)");
                statement.execute("INSERT INTO pg_temp.performance_video_links VALUES ('" + artist.getId() + "')");

                statement.executeUpdate(
                        "UPDATE public.users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'");

                assertThat(count(statement, "pg_temp.performance_video_links"))
                        .as("임시 표")
                        .isOne();
            } finally {
                statement.execute("DROP TABLE IF EXISTS pg_temp.performance_video_links");
            }
        }

        assertThat(linkRows(artist)).as("실제 표").isZero();
    }

    @Test
    void 정지_탈퇴_계정과_EVENT_PARTNER의_행은_DB가_거절한다() {
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        User withdrawn = newUser(UserRole.ARTIST, "withdrawn@example.com");
        changeStatus(suspended, "SUSPENDED");
        changeStatus(withdrawn, "WITHDRAWN");

        for (User owner : new User[] {suspended, withdrawn, partner}) {
            assertThat(sqlState(() -> insertRow(owner, "YOUTUBE", YOUTUBE_ID, null, "영상")))
                    .as(owner.getEmail())
                    .isEqualTo("23514");
        }
    }

    @Test
    void 임시_users에_ACTIVE_행을_둔_연결에서도_실제로_정지된_아티스트의_행은_거절한다() throws Exception {
        changeStatus(artist, "SUSPENDED");

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("CREATE TEMP TABLE users (id uuid, role text, status text)");
                statement.execute("INSERT INTO pg_temp.users VALUES ('" + artist.getId() + "', 'ARTIST', 'ACTIVE')");

                assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO public.performance_video_links"
                                + " (id, artist_id, platform, video_id, title, created_at) VALUES (gen_random_uuid(), '"
                                + artist.getId() + "', 'YOUTUBE', '" + YOUTUBE_ID + "', '영상', now())"))
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("23514"));
            } finally {
                statement.execute("DROP TABLE IF EXISTS pg_temp.users");
            }
        }
    }

    @Test
    void 아티스트당_11번째_행은_상한_제약으로_거절된다() {
        insertYoutubeRows(artist, 10);

        assertThatThrownBy(() -> insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "11번째"))
                .rootCause()
                .isInstanceOfSatisfying(PSQLException.class, e -> {
                    assertThat(e.getSQLState()).isEqualTo("23514");
                    assertThat(e.getServerErrorMessage().getConstraint()).isEqualTo("ck_performance_video_links_limit");
                });
        assertThat(linkRows(artist)).isEqualTo(10);
    }

    @Test
    void 다른_아티스트의_행은_상한에_세지_않는다() {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertYoutubeRows(other, 10);

        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        assertThat(linkRows(artist)).isOne();
    }

    @Test
    void READ_COMMITTED가_아닌_트랜잭션의_INSERT는_거절된다() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement statement = connection.createStatement()) {
                assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO performance_video_links"
                                + " (id, artist_id, platform, video_id, title, created_at) VALUES (gen_random_uuid(), '"
                                + artist.getId() + "', 'YOUTUBE', '" + YOUTUBE_ID + "', '영상', now())"))
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("25000"));
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 행의_아티스트를_바꾸는_UPDATE는_거절된다() {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");

        assertThat(sqlState(() -> jdbcTemplate.update(
                        "UPDATE performance_video_links SET artist_id = ? WHERE artist_id = ?",
                        other.getId(),
                        artist.getId())))
                .isEqualTo("23514");
        assertThat(linkRows(artist)).isOne();
    }

    @Test
    void 행의_영상_ID를_바꾸는_UPDATE는_거절되고_행이_그대로다() {
        assertLinkUpdateRejected("video_id = 'AAAAAAAAA01'");
    }

    @Test
    void 행의_플랫폼과_영상_ID를_함께_바꾸는_UPDATE는_거절되고_행이_그대로다() {
        assertLinkUpdateRejected("platform = 'VIMEO', video_id = '123456789'");
    }

    @Test
    void 행의_등록_번호를_바꾸는_UPDATE는_거절되고_행이_그대로다() {
        assertLinkUpdateRejected("seq = seq + 1000000");
    }

    @Test
    void 행의_추가_시각을_바꾸는_UPDATE는_거절되고_행이_그대로다() {
        assertLinkUpdateRejected("created_at = created_at + interval '1 day'");
    }

    @Test
    void 행의_id를_바꾸는_UPDATE는_거절되고_행이_그대로다() {
        assertLinkUpdateRejected("id = gen_random_uuid()");
    }

    @Test
    void 제목만_바꾸는_UPDATE는_성공한다() {
        UUID id = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "옛 제목");

        jdbcTemplate.update("UPDATE performance_video_links SET title = '새 제목' WHERE id = ?", id);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT title FROM performance_video_links WHERE id = ?", String.class, id))
                .isEqualTo("새 제목");
    }

    @Test
    void 지운_링크_기록의_영상_ID를_바꾸는_UPDATE는_거절되고_기록이_그대로다() {
        assertDeletionUpdateRejected("video_id = 'AAAAAAAAA01'");
    }

    @Test
    void 지운_링크_기록의_등록_번호를_바꾸는_UPDATE는_거절되고_기록이_그대로다() {
        assertDeletionUpdateRejected("link_seq = link_seq + 1000000");
    }

    @Test
    void 지운_링크_기록의_지운_시각을_바꾸는_UPDATE는_성공한다() {
        UUID id = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", id);

        jdbcTemplate.update(
                "UPDATE performance_video_link_deletions SET deleted_at = deleted_at + interval '1 hour' WHERE id = ?",
                id);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at > now() FROM performance_video_link_deletions WHERE id = ?",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void 신고_처리_기록의_영상_ID를_바꾸는_UPDATE는_거절되고_기록이_그대로다() {
        assertTakedownUpdateRejected("video_id = 'AAAAAAAAA01'");
    }

    @Test
    void 신고_처리_기록의_기록_시각을_바꾸는_UPDATE는_거절되고_기록이_그대로다() {
        assertTakedownUpdateRejected("recorded_at = recorded_at + interval '1 day'");
    }

    private void assertDeletionUpdateRejected(String setClause) {
        UUID id = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", id);
        String selectRow = "SELECT id, artist_id, platform, video_id, link_seq, deleted_at"
                + " FROM performance_video_link_deletions WHERE id = ?";
        var before = jdbcTemplate.queryForMap(selectRow, id);

        assertThat(sqlState(() -> jdbcTemplate.update(
                        "UPDATE performance_video_link_deletions SET " + setClause + " WHERE id = ?", id)))
                .isEqualTo("23514");

        assertThat(jdbcTemplate.queryForMap(selectRow, id)).as("지운 링크 기록").isEqualTo(before);
    }

    private void assertTakedownUpdateRejected(String setClause) {
        jdbcTemplate.update(
                "INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                        + " VALUES ('YOUTUBE', ?, ?, now())",
                YOUTUBE_ID,
                artist.getId());
        String selectRow =
                "SELECT id, platform, video_id, artist_id, recorded_at" + " FROM performance_video_link_takedowns";
        var before = jdbcTemplate.queryForMap(selectRow);

        assertThat(sqlState(() -> jdbcTemplate.update("UPDATE performance_video_link_takedowns SET " + setClause)))
                .isEqualTo("23514");

        assertThat(jdbcTemplate.queryForMap(selectRow)).as("신고 처리 기록").isEqualTo(before);
    }

    private void assertLinkUpdateRejected(String setClause) {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "내 영상");
        String selectRow =
                "SELECT id, platform, video_id, seq, created_at FROM performance_video_links" + " WHERE artist_id = ?";
        var before = jdbcTemplate.queryForMap(selectRow, artist.getId());

        assertThat(sqlState(() -> jdbcTemplate.update(
                        "UPDATE performance_video_links SET " + setClause + " WHERE artist_id = ?", artist.getId())))
                .isEqualTo("23514");

        assertThat(jdbcTemplate.queryForMap(selectRow, artist.getId())).as("행").isEqualTo(before);
    }

    /** 새 함수가 search_path 고정을 빠뜨리면 여기서 걸린다. */
    @Test
    void 트리거_함수는_모두_search_path를_고정한다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT p.proname || ' ' || coalesce(array_to_string(p.proconfig, ';'), '')"
                                + " FROM pg_proc p WHERE p.proname LIKE 'performance\\_video\\_link%'",
                        String.class))
                .containsExactlyInAnyOrder(
                        "performance_video_links_insert_guard search_path=pg_catalog, pg_temp",
                        "performance_video_links_keep_owner search_path=pg_catalog, pg_temp",
                        "performance_video_links_erase_on_withdrawal search_path=pg_catalog, pg_temp",
                        "performance_video_links_record_deletion search_path=pg_catalog, pg_temp",
                        "performance_video_links_cleanup_deletions search_path=pg_catalog, pg_temp",
                        "performance_video_links_check_commit_age search_path=pg_catalog, pg_temp",
                        "performance_video_link_deletions_keep_record search_path=pg_catalog, pg_temp",
                        "performance_video_link_takedowns_reject_update search_path=pg_catalog, pg_temp");
    }

    private static long count(Statement statement, String table) throws SQLException {
        try (ResultSet rows = statement.executeQuery("SELECT count(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
