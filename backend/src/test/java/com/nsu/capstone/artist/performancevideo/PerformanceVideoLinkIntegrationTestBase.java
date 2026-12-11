package com.nsu.capstone.artist.performancevideo;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.dao.DataAccessException;

abstract class PerformanceVideoLinkIntegrationTestBase extends EventIntegrationTestBase {

    static final String YOUTUBE_ID = "dQw4w9WgXcQ";

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 링크가 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deletePerformanceVideoLinks() {
        jdbcTemplate.update("DELETE FROM performance_video_links");
    }

    /** 운영자 SQL처럼 앱을 거치지 않고 한 행을 넣는다. */
    UUID insertRow(User owner, String platform, String videoId, String vimeoHash, String title) {
        UUID id = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO performance_video_links (id, artist_id, platform, video_id, vimeo_hash, title, created_at)
                VALUES (?, ?, ?, ?, ?, ?, now())""", id, owner.getId(), platform, videoId, vimeoHash, title);
        return id;
    }

    /** 한 문장으로 {@code count}개의 YouTube 행을 넣는다. 영상 ID는 {@code AAAAAAAAA00}부터 차례로다. */
    void insertYoutubeRows(User owner, int count) {
        jdbcTemplate.update("""
                INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)
                SELECT gen_random_uuid(), CAST(? AS uuid), 'YOUTUBE', 'AAAAAAAAA' || lpad(n::text, 2, '0'), '영상 ' || n,
                       now() + n * INTERVAL '1 second'
                FROM generate_series(0, ? - 1) AS n""", owner.getId(), count);
    }

    long linkRows(User owner) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_links WHERE artist_id = ?", Long.class, owner.getId());
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    /** 실행한 문장이 DB 오류로 끝나면 그 SQLState, 성공하면 "OK"다. */
    static String sqlState(Runnable statement) {
        try {
            statement.run();
            return "OK";
        } catch (DataAccessException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null) {
                    return sql.getSQLState();
                }
            }
            throw exception;
        }
    }
}
