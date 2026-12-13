package com.nsu.capstone.artist.performancevideo;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** 앱이 1분 뒤에 도는 예약 정리가 시험 중 기록 표를 건드리지 않게 첫 지연을 길게 둔다. 정리 작업을 보는 시험은 {@code @DynamicPropertySource}로 짧게 덮는다. */
@TestPropertySource(properties = "performance-video-link.record-sweep-initial-delay=PT1H")
abstract class PerformanceVideoLinkIntegrationTestBase extends EventIntegrationTestBase {

    static final String YOUTUBE_ID = "dQw4w9WgXcQ";
    static final String MY_PATH = "/api/v1/me/performance-video-links";

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /**
     * 링크가 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. 링크를 지우면 지운 링크 기록이 생기고 기록 표는 외래키가 없어
     * 사용자 정리로 지워지지 않으므로, 링크를 지운 뒤에 기록 표도 비운다. 안 비우면 만료 기록 100개 한도 시험이 앞 시험이 남긴 만료 기록에 흔들린다.
     */
    @AfterEach
    void deletePerformanceVideoLinks() {
        jdbcTemplate.update("DELETE FROM performance_video_links");
        jdbcTemplate.update("DELETE FROM performance_video_link_takedowns");
        jdbcTemplate.update("DELETE FROM performance_video_link_deletions");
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

    static Map<String, Object> body(String url, String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("url", url);
        body.put("title", title);
        return body;
    }

    ResultActions postLink(User caller, Object body) throws Exception {
        return postRaw(caller, objectMapper.writeValueAsString(body));
    }

    ResultActions postRaw(User caller, String json) throws Exception {
        return mockMvc.perform(post(MY_PATH)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json));
    }

    ResultActions deleteLink(User caller, String performanceVideoLinkId) throws Exception {
        return mockMvc.perform(delete(MY_PATH + "/" + performanceVideoLinkId).header("Authorization", bearer(caller)));
    }

    ResultActions getLinks(User caller, String artistId) throws Exception {
        return mockMvc.perform(get("/api/v1/artists/" + artistId + "/performance-video-links")
                .header("Authorization", bearer(caller)));
    }

    /** 추가하고 응답의 {@code id}를 돌려준다. */
    String addedId(User caller, String url, String title) throws Exception {
        String json = postLink(caller, body(url, title))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(json).get("id").asString();
    }

    long linkRows(User owner) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_links WHERE artist_id = ?", Long.class, owner.getId());
    }

    /**
     * 이 DB의 기본 격리 수준을 바꾸고, 풀의 연결을 새로 열게 한다. SavedArtistIntegrationTestBase와 같은 방법이다(그 클래스는 다른 패키지의
     * 패키지 전용이라 쓸 수 없다). 시험은 {@code finally}에서 {@code "TO DEFAULT"}로 되돌린다.
     *
     * <p>연결을 모두 빌린 뒤에 비운다. 바로 비우면 바꾸기 전 설정으로 만들던 연결이 비운 뒤에 풀에 들어와 남아, 다음 테스트가 바뀐 격리 수준을 물려받는다.
     */
    void useDefaultIsolation(DataSource dataSource, String setting) throws SQLException {
        String database = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        jdbcTemplate.execute("ALTER DATABASE \"" + database + "\" SET default_transaction_isolation " + setting);
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        List<Connection> borrowed = new ArrayList<>();
        try {
            while (borrowed.size() < pool.getMaximumPoolSize()) {
                borrowed.add(pool.getConnection());
            }
            pool.getHikariPoolMXBean().softEvictConnections();
        } finally {
            for (Connection connection : borrowed) {
                connection.close();
            }
        }
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    /** 다른 연결이 이 조각이 든 문장으로 잠금을 기다리거나 {@code future}가 끝날 때까지 기다린다. 기다릴 일이 없는 구현은 끝나는 것도 정상이다. */
    void awaitLockWaitOrDone(String queryFragment, Future<?> future) throws InterruptedException {
        for (int attempt = 0; attempt < 30 && !future.isDone(); attempt++) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(100);
        }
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
