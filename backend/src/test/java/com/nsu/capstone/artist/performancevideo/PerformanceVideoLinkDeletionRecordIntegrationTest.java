package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 17 §5.1 "지운 링크 기록"과 §9 "지운 링크 기록". 링크가 어떤 경로로 지워져도 그 {@code id}와 지운 시각이 남는다(ADR external_links/01 15번). */
class PerformanceVideoLinkDeletionRecordIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    @Autowired
    DataSource dataSource;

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
    void 탈퇴_트리거가_지운_링크의_기록은_탈퇴_함수가_바로_지운다() {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        changeStatus(artist, "WITHDRAWN");

        assertThat(recordedDeletions(link)).isZero();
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
    void 기록_표에는_id와_소유_아티스트와_지운_시각_세_칸만_있다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT column_name FROM information_schema.columns"
                                + " WHERE table_schema = 'public' AND table_name = 'performance_video_link_deletions'",
                        String.class))
                .containsExactlyInAnyOrder("id", "artist_id", "deleted_at");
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
