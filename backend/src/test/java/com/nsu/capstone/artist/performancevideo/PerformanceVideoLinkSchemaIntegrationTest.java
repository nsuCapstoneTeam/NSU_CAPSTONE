package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 17 §5.1 "DB가 지키는 것"과 §9 "DB 제약". 운영자 SQL처럼 앱을 거치지 않은 INSERT도 막힌다. */
class PerformanceVideoLinkSchemaIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String CHECK_VIOLATION = "23514";

    private long registrationNumber(UUID link) {
        return jdbcTemplate.queryForObject("SELECT seq FROM performance_video_links WHERE id = ?", Long.class, link);
    }

    @Test
    void 형식에_맞는_YouTube와_해시가_있는_Vimeo_행은_들어간다() {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "축제 라이브");
        insertRow(artist, "VIMEO", "76979871", "a1b2c3d4e5", "단독 공연");

        assertThat(linkRows(artist)).isEqualTo(2);
    }

    @Test
    void 형식_밖_영상_ID와_플랫폼은_거절된다() {
        assertThat(sqlState(() -> insertRow(artist, "YOUTUBE", "dQw4w9WgXc", null, "제목")))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> insertRow(artist, "YOUTUBE", "dQw4w9WgXc!", null, "제목")))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> insertRow(artist, "VIMEO", "12345", null, "제목")))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> insertRow(artist, "VIMEO", YOUTUBE_ID, null, "제목")))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> insertRow(artist, "TIKTOK", YOUTUBE_ID, null, "제목")))
                .isEqualTo(CHECK_VIOLATION);
    }

    @Test
    void 해시는_VIMEO에만_형식에_맞게_들어간다() {
        assertThat(sqlState(() -> insertRow(artist, "YOUTUBE", YOUTUBE_ID, "a1b2c3d4e5", "제목")))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> insertRow(artist, "VIMEO", "76979871", "A1B2C3D4E5", "제목")))
                .isEqualTo(CHECK_VIOLATION);
    }

    @Test
    void 공백만인_제목과_61자_제목은_거절된다() {
        assertThat(sqlState(() -> insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, " \u00A0\t\u3000")))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "가".repeat(61))))
                .isEqualTo("22001");
        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 신고_처리_기록은_대상_아티스트를_비울_수_있고_플랫폼과_있는_아티스트만_받는다() {
        String insert = "INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                + " VALUES (?, ?, ?::uuid, now())";

        assertThat(sqlState(() -> jdbcTemplate.update(insert, "YOUTUBE", YOUTUBE_ID, null)))
                .isEqualTo("OK");
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "VIMEO", "76979871", artist.getId())))
                .isEqualTo("OK");
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "TIKTOK", YOUTUBE_ID, null)))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "YOUTUBE", YOUTUBE_ID, UUID.randomUUID())))
                .isEqualTo("23503");
        assertThat(sqlState(() -> jdbcTemplate.update(insert, null, YOUTUBE_ID, null)))
                .isEqualTo("23502");
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "YOUTUBE", null, null)))
                .isEqualTo("23502");
        assertThat(sqlState(() -> jdbcTemplate.update(
                        "INSERT INTO performance_video_link_takedowns (platform, video_id) VALUES ('YOUTUBE', ?)",
                        YOUTUBE_ID)))
                .isEqualTo("23502");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_takedowns WHERE id IS NOT NULL", Long.class))
                .isEqualTo(2);
    }

    @Test
    void 신고_처리_기록의_영상_ID는_링크_표와_같은_형식만_받는다() {
        String insert =
                "INSERT INTO performance_video_link_takedowns (platform, video_id, recorded_at) VALUES (?, ?, now())";

        assertThat(sqlState(() -> jdbcTemplate.update(insert, "YOUTUBE", "dQw4w9WgXc")))
                .as("10자 YouTube ID")
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "YOUTUBE", "<영상 ID>")))
                .as("예시 값")
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "VIMEO", "12345")))
                .as("5자리 Vimeo ID")
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "VIMEO", YOUTUBE_ID)))
                .as("Vimeo에 YouTube 형식")
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "YOUTUBE", YOUTUBE_ID)))
                .isEqualTo("OK");
        assertThat(sqlState(() -> jdbcTemplate.update(insert, "VIMEO", "76979871")))
                .isEqualTo("OK");
    }

    @Test
    void 탈퇴_트리거의_지운_링크_기록_조회는_표_전체를_읽지_않고_색인을_쓴다() {
        jdbcTemplate.update("""
                INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)
                SELECT gen_random_uuid(), gen_random_uuid(), now() FROM generate_series(1, 10000)""");
        String plan;
        try {
            jdbcTemplate.execute("ANALYZE performance_video_link_deletions");
            plan = String.join(
                    "\n",
                    jdbcTemplate.queryForList(
                            "EXPLAIN DELETE FROM performance_video_link_deletions WHERE artist_id = '" + artist.getId()
                                    + "'",
                            String.class));
        } finally {
            jdbcTemplate.update("DELETE FROM performance_video_link_deletions");
        }

        assertThat(plan).as("탈퇴 트리거와 같은 조건의 실행 계획").doesNotContain("Seq Scan");
    }

    @Test
    void 등록_번호는_DB가_넣은_순서대로_매기고_직접_넣은_값은_무시한다() {
        UUID first = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "첫째");
        UUID second = insertRow(artist, "VIMEO", "76979871", null, "둘째");
        UUID withOwnNumber = UUID.randomUUID();

        assertThat(registrationNumber(first)).isLessThan(registrationNumber(second));
        assertThat(sqlState(() -> jdbcTemplate.update(
                        "INSERT INTO performance_video_links (id, seq, artist_id, platform, video_id, title, created_at)"
                                + " VALUES (?, 1, ?, 'YOUTUBE', 'AAAAAAAAA99', '제목', now())",
                        withOwnNumber,
                        artist.getId())))
                .isEqualTo("OK");
        assertThat(registrationNumber(withOwnNumber))
                .as("넣은 1은 덮어쓰고 가드가 매긴다")
                .isGreaterThan(registrationNumber(second));
    }

    @Test
    void 지운_링크_기록은_플랫폼_영상_ID_등록_번호가_셋_다_있거나_셋_다_없어야_한다() {
        String insert =
                "INSERT INTO performance_video_link_deletions (id, artist_id, platform, video_id, link_seq, deleted_at)"
                        + " VALUES (?, ?, ?, ?, ?, now())";
        UUID id = UUID.randomUUID();

        assertThat(sqlState(() -> jdbcTemplate.update(insert, id, artist.getId(), "YOUTUBE", YOUTUBE_ID, null)))
                .as("등록 번호만 없음")
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> jdbcTemplate.update(insert, id, artist.getId(), null, null, 7L)))
                .as("등록 번호만 있음")
                .isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> jdbcTemplate.update(insert, id, artist.getId(), "YOUTUBE", YOUTUBE_ID, 7L)))
                .isEqualTo("OK");
        assertThat(sqlState(() -> jdbcTemplate.update(insert, UUID.randomUUID(), artist.getId(), null, null, null)))
                .isEqualTo("OK");
    }

    @Test
    void 같은_아티스트의_같은_영상은_하나다() {
        insertRow(artist, "VIMEO", "76979871", null, "하나");

        assertThat(sqlState(() -> insertRow(artist, "VIMEO", "76979871", "a1b2c3d4e5", "둘")))
                .isEqualTo("23505");
    }
}
