package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.logging.LogCapture;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

/**
 * 17 §9 "운영 관측", ADR external_links/01 13번: 제목과 주소(영상 ID 포함)는 로그에 남지 않고, 이 모듈의 로그 문장은 잠금 대기 초과·교착 WARN
 * 둘이다. API의 WARN은 아티스트 ID와 SQLState만, 기록 예약 정리의 WARN은 SQLState만 담는다. 가짜 값을 넣고 배포 설정 인코더가 만든 출력 바이트를 본다.
 */
class PerformanceVideoLinkLogPrivacyIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String TITLE = "sentinel-title-7d2f";
    private static final String VIDEO_ID = "Snt7d2fQxZ9";
    private static final String URL = "https://youtu.be/" + VIDEO_ID;

    @Autowired
    Environment environment;

    @Autowired
    DataSource dataSource;

    @Autowired
    PerformanceVideoLinkRecordSweeper sweeper;

    @Test
    void 잠금_대기_초과_503의_WARN_로그에는_아티스트_ID와_SQLState만_남는다() throws Exception {
        try (LogCapture capture = LogCapture.start(environment);
                Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("SELECT pg_advisory_xact_lock(hashtextextended('performance_video_links:' || '"
                        + artist.getId() + "', 0))");
                postLink(artist, body(URL, TITLE))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_BUSY"));
            } finally {
                holder.rollback();
            }

            // 양성 대조: 줄이 없으면 아래 "없다" 검사가 빈 캡처로 통과하지 못한다
            List<String> warnings = capture.lines().stream()
                    .filter(line -> line.contains("\"level\":\"WARN\"")
                            && line.contains("PerformanceVideoLinkService")
                            && line.contains(artist.getId().toString())
                            && line.contains("55P03"))
                    .toList();
            assertThat(warnings).as("잠금 대기 초과 WARN 줄").hasSize(1);
            assertNoSentinel(capture);
        }
    }

    @Test
    void 기록_예약_정리의_잠금_대기_초과_WARN_로그에는_SQLState만_남고_성공한_실행은_로그가_없다() throws Exception {
        String recordedId = jdbcTemplate.queryForObject("SELECT gen_random_uuid()::text", String.class);
        try (LogCapture capture = LogCapture.start(environment);
                Connection holder = dataSource.getConnection()) {
            sweeper.sweep();
            assertThat(sweeperLines(capture)).as("잠금이 없을 때 정리 실행이 남긴 줄").isEmpty();

            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("LOCK TABLE performance_video_links IN SHARE ROW EXCLUSIVE MODE");
                sweeper.sweep();
            } finally {
                holder.rollback();
            }

            List<String> warnings = sweeperLines(capture);
            assertThat(warnings).as("정리 실행의 WARN 줄").hasSize(1);
            assertThat(warnings.get(0)).contains("\"level\":\"WARN\"").contains("55P03");
            assertThat(warnings.get(0))
                    .doesNotContain(artist.getId().toString())
                    .doesNotContain(recordedId);
        }
    }

    private static List<String> sweeperLines(LogCapture capture) {
        return capture.lines().stream()
                .filter(line -> line.contains("PerformanceVideoLinkRecordSweeper"))
                .toList();
    }

    @Test
    void 추가와_조회에_성공해도_출력_바이트에_제목과_주소가_없다() throws Exception {
        try (LogCapture capture = LogCapture.start(environment)) {
            postLink(artist, body(URL, TITLE)).andExpect(status().isCreated());
            getLinks(partner, artist.getId().toString()).andExpect(status().isOk());

            assertNoSentinel(capture);
        }
    }

    @Test
    void 거절된_추가도_출력_바이트에_제목과_주소가_없다() throws Exception {
        insertRow(artist, "YOUTUBE", VIDEO_ID, null, "앞 영상");
        try (LogCapture capture = LogCapture.start(environment)) {
            postLink(artist, body(URL, TITLE))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS"));
            postLink(artist, body("https://music.youtube.com/watch?v=" + VIDEO_ID, TITLE))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("PERFORMANCE_VIDEO_LINK_URL_INVALID"));
            postLink(artist, body(URL, TITLE + "x".repeat(61 - TITLE.length())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

            assertNoSentinel(capture);
        }
    }

    @Test
    void 깨진_JSON이어도_출력_바이트에_제목과_주소가_없다() throws Exception {
        try (LogCapture capture = LogCapture.start(environment)) {
            postRaw(artist, "{\"title\":\"" + TITLE + "\",\"url\":\"" + URL + "\",")
                    .andExpect(status().isBadRequest());

            assertThat(capture.lines()).as("깨진 JSON 요청이 남긴 로그 줄").isNotEmpty();
            assertNoSentinel(capture);
        }
    }

    /** 가짜 값이 든 줄의 개수만 실패 메시지에 담는다. 줄 전체를 담으면 값이 테스트 로그에 다시 나온다. */
    private static void assertNoSentinel(LogCapture capture) {
        assertThat(capture.lines().stream()
                        .filter(line -> line.contains(TITLE) || line.contains(VIDEO_ID))
                        .count())
                .as("가짜 제목이나 영상 ID가 든 줄")
                .isZero();
    }
}
