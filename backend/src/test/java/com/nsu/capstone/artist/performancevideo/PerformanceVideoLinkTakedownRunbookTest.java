package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.artist.performancevideo.PerformanceVideoLinkRunbookSql.Step;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17 §9 "runbook": runbook의 "공연 영상 링크 찾기"·"공연 영상 링크 신고 처리 SQL"·"공연 영상 링크 신고 처리 기록 찾기" 절 SQL을 실제 PostgreSQL에서 돌린다
 * ({@code ExternalAccountTakedownRunbookTest}와 같은 방식). 신고는 24시간 안에 처리해야 하므로 사고 날 처음 돌려 보다 틀린 것을 알게
 * 되지 않게 한다.
 *
 * <p>Gradle은 runbook(.md)을 테스트 입력으로 알지 못한다. runbook만 고쳤을 때는
 * {@code ./gradlew cleanTest test --tests '*PerformanceVideoLinkTakedownRunbookTest'}로 강제로 돌린다.
 */
class PerformanceVideoLinkTakedownRunbookTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/external_account_takedown.md");
    private static final Pattern TAKEDOWN_BLOCK = Pattern.compile("(?s)### 공연 영상 링크 신고 처리 SQL.*?```sql\\n(.*?)```");

    private static final long WAIT_SECONDS = 10;

    @Autowired
    DataSource dataSource;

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
    void 이미_탈퇴한_대상_아티스트를_주면_결과_줄도_기록도_삭제도_없다() throws IOException {
        User withdrawn = newUser(UserRole.ARTIST, "runbook-withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");
        UUID otherSame = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");

        List<Map<String, String>> rows =
                takedown("YOUTUBE", YOUTUBE_ID, withdrawn.getId().toString());

        assertThat(takedownResultRows(rows)).as("처리 결과 줄").isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("신고 처리 기록")
                .isZero();
        assertThat(ids()).as("남은 링크").containsExactly(otherSame);
    }

    @Test
    void 신고_처리가_대상의_users_행을_잡은_동안_탈퇴는_기다리고_커밋되면_탈퇴_트리거가_그_기록을_지운다() throws Exception {
        // 대상의 링크가 없어야 users 행 잠금만이 탈퇴를 기다리게 한다(링크가 있으면 삭제한 행 잠금이 먼저 막는다).
        List<Step> withoutCommit =
                PerformanceVideoLinkRunbookSql.withoutCommit(PerformanceVideoLinkRunbookSql.takedownSteps());

        try (Connection takedown = dataSource.getConnection();
                Statement statement = takedown.createStatement()) {
            PerformanceVideoLinkRunbookSql.run(
                    takedown,
                    withoutCommit,
                    PerformanceVideoLinkRunbookSql.takedownVariables(
                            "YOUTUBE", YOUTUBE_ID, artist.getId().toString()));
            Future<?> withdrawal = executor.submit(() -> changeStatus(artist, "WITHDRAWN"));
            awaitLockWait("UPDATE users");
            assertThat(withdrawal).as("신고 처리가 커밋되기 전의 탈퇴").isNotDone();
            statement.execute("COMMIT");
            withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_takedowns WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .as("탈퇴 뒤 그 아티스트를 대상으로 한 신고 처리 기록")
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .as("탈퇴 뒤 그 아티스트의 지운 링크 기록")
                .isZero();
    }

    @Test
    void 대상을_ALL로_주면_그_영상의_기록_이전_행이_모두_지워지고_다른_영상은_남으며_결과_줄과_지운_링크_기록이_남는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-other@example.com");
        UUID reported = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        UUID kept = insertRow(artist, "VIMEO", "76979871", null, "다른 영상");
        UUID otherSame = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");

        List<Map<String, String>> found = lookup("YOUTUBE", YOUTUBE_ID);
        assertThat(found)
                .extracting(row -> row.get("id"))
                .containsExactlyInAnyOrder(reported.toString(), otherSame.toString());

        List<Map<String, String>> all = takedown("YOUTUBE", YOUTUBE_ID, "ALL");
        List<Map<String, String>> rows = takedownResultRows(all);

        assertThat(ids()).containsExactly(kept);
        assertThat(all)
                .as("알림 대상: 지운 두 링크의 아티스트")
                .filteredOn(row -> row.containsKey("deleted_at"))
                .extracting(row -> row.get("artist_id"))
                .containsExactlyInAnyOrder(
                        artist.getId().toString(), other.getId().toString());
        assertThat(rows)
                .extracting(row -> row.get("link_id"))
                .containsExactlyInAnyOrder(reported.toString(), otherSame.toString());
        assertThat(rows.stream().map(row -> row.get("takedown_id")).distinct()).hasSize(1);
        assertThat(rows)
                .extracting(row -> row.get("artist_id") + "/" + row.get("title"))
                .containsExactlyInAnyOrder(artist.getId() + "/신고된 영상", other.getId() + "/함께 한 공연");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE (id, artist_id) IN ((?, ?), (?, ?))",
                        Long.class,
                        reported,
                        artist.getId(),
                        otherSame,
                        other.getId()))
                .isEqualTo(2L);
    }

    @Test
    void 신고_처리_SQL이_지운_링크의_기록에는_그_행의_플랫폼과_영상_ID가_남는다() throws IOException {
        UUID reported = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");

        takedown("YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT platform || '/' || video_id FROM performance_video_link_deletions WHERE id = ?",
                        String.class,
                        reported))
                .isEqualTo("YOUTUBE/" + YOUTUBE_ID);
    }

    @Test
    void 대상_아티스트를_주면_그_아티스트의_행만_지워지고_같은_영상의_다른_아티스트_행은_남는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-target@example.com");
        UUID reported = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "사칭 영상");
        UUID otherSame = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");

        List<Map<String, String>> rows =
                takedown("YOUTUBE", YOUTUBE_ID, artist.getId().toString());

        assertThat(ids()).containsExactly(otherSame);
        assertThat(takedownResultRows(rows))
                .extracting(row -> row.get("link_id"))
                .containsExactly(reported.toString());
    }

    @Test
    void 맞는_행이_0개여도_신고_처리_기록이_남고_결과는_link_id가_빈_한_줄이다() throws IOException {
        List<Map<String, String>> rows = takedown("YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("link_id")).isNull();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_takedowns WHERE id = ?::uuid",
                        Long.class,
                        rows.get(0).get("takedown_id")))
                .isOne();
    }

    @Test
    void 기록_시각_뒤에_추가된_같은_영상_행은_신고_처리_SQL과_같은_ID_재실행_둘_다에서_남는다() throws IOException {
        UUID later = insertLinkCreatedAt(artist, YOUTUBE_ID, "now() + interval '1 hour'");
        String id = UUID.randomUUID().toString();

        List<Map<String, String>> rows = takedownResultRows(takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL"));
        assertThat(ids()).containsExactly(later);
        assertThat(rows).extracting(row -> row.get("link_id")).containsOnlyNulls();

        List<Map<String, String>> rerun = takedownResultRows(takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL"));
        assertThat(ids()).containsExactly(later);
        assertThat(rerun).extracting(row -> row.get("link_id")).containsOnlyNulls();
    }

    @Test
    void 앱_시계가_DB보다_1시간_앞서도_API로_추가한_링크는_이어진_신고_처리가_지운다() throws Exception {
        clock.set(Instant.now().plus(Duration.ofHours(1)));
        postLink(artist, body("https://youtu.be/" + YOUTUBE_ID, "앱 시계가 앞선 링크")).andExpect(status().isCreated());

        List<Map<String, String>> rows = takedown("YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(ids()).as("신고 처리 뒤 남은 링크").isEmpty();
        assertThat(takedownResultRows(rows))
                .extracting(row -> row.get("link_id"))
                .doesNotContainNull();
    }

    @Test
    void 앱_시계가_DB보다_1시간_뒤여도_신고_처리_뒤에_API로_추가한_링크는_같은_ID_재실행_뒤에도_남는다() throws Exception {
        clock.set(Instant.now().minus(Duration.ofHours(1)));
        String takedownId = UUID.randomUUID().toString();
        takedown(takedownId, "YOUTUBE", YOUTUBE_ID, "ALL");
        postLink(artist, body("https://youtu.be/" + YOUTUBE_ID, "신고 처리 뒤에 추가한 링크"))
                .andExpect(status().isCreated());

        List<Map<String, String>> rerun = takedownResultRows(takedown(takedownId, "YOUTUBE", YOUTUBE_ID, "ALL"));

        assertThat(ids()).as("재실행 뒤 남은 링크").hasSize(1);
        assertThat(rerun).extracting(row -> row.get("link_id")).containsOnlyNulls();
    }

    @Test
    void 신고_처리_SQL이_끝날_때_커밋되지_않은_추가는_0줄이고_그_추가가_커밋된_뒤_같은_ID_재실행이_그_줄을_지운다() throws Exception {
        try (Connection adding = dataSource.getConnection();
                Statement addition = adding.createStatement()) {
            addition.execute("BEGIN");
            addition.execute(
                    "INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)"
                            + " VALUES (gen_random_uuid(), '" + artist.getId() + "', 'YOUTUBE', '" + YOUTUBE_ID
                            + "', '진행 중인 추가', now())");

            String id = UUID.randomUUID().toString();
            List<Map<String, String>> takedown = takedownResultRows(takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL"));
            addition.execute("COMMIT");

            assertThat(takedown).hasSize(1);
            assertThat(takedown.get(0).get("link_id")).as("신고 처리 SQL이 지운 줄").isNull();
            assertThat(ids()).as("신고 처리 SQL이 보지 못한 추가").hasSize(1);

            List<Map<String, String>> rerun = takedownResultRows(takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL"));

            assertThat(rerun).hasSize(1);
            assertThat(rerun.get(0).get("link_id")).as("재실행이 지운 줄").isNotNull();
            assertThat(ids()).isEmpty();
        }
    }

    @Test
    void 같은_ID_재실행은_기록_이전_행을_지우고_줄을_돌려주며_한_번_더_돌리면_빈_한_줄이다() throws IOException {
        String takedownId = UUID.randomUUID().toString();
        takedown(takedownId, "YOUTUBE", YOUTUBE_ID, "ALL");
        UUID missed = insertLinkCreatedAt(
                artist,
                YOUTUBE_ID,
                "(SELECT recorded_at FROM performance_video_link_takedowns WHERE id = '" + takedownId
                        + "') - interval '1 minute'");

        List<Map<String, String>> first = takedownResultRows(takedown(takedownId, "YOUTUBE", YOUTUBE_ID, "ALL"));
        assertThat(first).hasSize(1);
        assertThat(first.get(0).get("link_id")).isEqualTo(missed.toString());
        assertThat(first.get(0).get("artist_id")).isEqualTo(artist.getId().toString());
        assertThat(ids()).isEmpty();

        List<Map<String, String>> again = takedownResultRows(takedown(takedownId, "YOUTUBE", YOUTUBE_ID, "ALL"));
        assertThat(again).hasSize(1);
        assertThat(again.get(0).get("link_id")).isNull();
    }

    /** a. 결과를 놓친 운영자는 접수 기록의 같은 ID와 같은 값으로 다시 실행한다. 첫 기록 시각으로 지우므로 다시 넣은 링크는 남고 기록은 한 줄이다. */
    @Test
    void 같은_ID_같은_값으로_다시_실행해도_신고_뒤_아티스트가_다시_넣은_링크는_남고_기록은_한_줄이며_기록_시각은_그대로다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        String id = UUID.randomUUID().toString();
        String recordedAt = takedownResultRows(takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL"))
                .get(0)
                .get("recorded_at");
        insertTakedown("now()");
        postLink(artist, body("https://youtu.be/" + YOUTUBE_ID, "신고 뒤 다시 넣은 링크"))
                .andExpect(status().isCreated());

        List<Map<String, String>> rerun = takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(takedownResultRows(rerun))
                .as("재실행의 처리 결과: 지운 링크 없음")
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("link_id")).isNull();
                    assertThat(row.get("recorded_at")).as("첫 기록 시각 그대로").isEqualTo(recordedAt);
                });
        assertThat(jdbcTemplate.queryForList("SELECT title FROM performance_video_links", String.class))
                .as("재실행 뒤에도 남은 다시 넣은 링크")
                .containsExactly("신고 뒤 다시 넣은 링크");
        List<Map<String, String>> records = takedownRecords("YOUTUBE", YOUTUBE_ID);
        assertThat(records).as("같은 영상의 기록은 한 줄(다른 영상의 기록은 빠진다)").hasSize(1);
        assertThat(records.get(0).get("takedown_id")).isEqualTo(id);
        assertThat(records.get(0).get("artist_id")).as("ALL로 처리한 기록의 대상").isNull();
        assertThat(records.get(0).get("recorded_at")).isEqualTo(recordedAt);
    }

    /** 위 시험의 대조: 같은 신고라도 새 ID를 만들어 실행하면 새 기록 시각이 잡혀 다시 넣은 링크까지 지운다. 그래서 runbook은 신고 한 건에 ID 하나를 쓰라고 적는다. */
    @Test
    void 같은_신고라도_새_ID로_실행하면_다시_넣은_링크까지_지우고_기록이_둘이_되며_기록_찾기는_첫_기록이_앞이다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        String firstId = takedownResultRows(takedown("YOUTUBE", YOUTUBE_ID, "ALL"))
                .get(0)
                .get("takedown_id");
        postLink(artist, body("https://youtu.be/" + YOUTUBE_ID, "신고 뒤 다시 넣은 링크"))
                .andExpect(status().isCreated());

        List<Map<String, String>> rerun = takedownResultRows(takedown("YOUTUBE", YOUTUBE_ID, "ALL"));

        assertThat(ids()).as("다시 실행이 지운 뒤").isEmpty();
        assertThat(rerun).extracting(row -> row.get("link_id")).doesNotContainNull();
        String secondId = rerun.get(0).get("takedown_id");
        assertThat(secondId).isNotEqualTo(firstId);
        assertThat(takedownRecords("YOUTUBE", YOUTUBE_ID))
                .extracting(row -> row.get("takedown_id"))
                .as("recorded_at 순서: 첫 기록이 앞이다")
                .containsExactly(firstId, secondId);
    }

    /** b. 같은 영상·대상이라도 ID가 다르면 기록이 따로다. 재실행은 자기 ID의 기록 시각으로만 지운다. */
    @Test
    void 다른_ID로_남은_같은_영상_기록과_섞이지_않고_ID마다_자기_기록_시각으로_지운다() throws Exception {
        String first = UUID.randomUUID().toString();
        String second = UUID.randomUUID().toString();
        takedown(first, "YOUTUBE", YOUTUBE_ID, "ALL");
        UUID between = insertLinkCreatedAt(
                artist,
                YOUTUBE_ID,
                "(SELECT recorded_at FROM performance_video_link_takedowns WHERE id = '" + first
                        + "') + interval '1 millisecond'");

        takedown(first, "YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(ids()).as("첫 ID의 재실행은 자기 기록 시각보다 늦은 링크를 지우지 않는다").containsExactly(between);

        List<Map<String, String>> secondRun = takedownResultRows(takedown(second, "YOUTUBE", YOUTUBE_ID, "ALL"));

        assertThat(secondRun).extracting(row -> row.get("link_id")).containsExactly(between.toString());
        assertThat(ids()).as("둘째 ID는 자기 기록 시각으로 그 링크를 지운다").isEmpty();
        assertThat(takedownRecords("YOUTUBE", YOUTUBE_ID))
                .extracting(row -> row.get("takedown_id"))
                .as("기록은 ID마다 한 줄씩")
                .containsExactly(first, second);
    }

    /** c. 결과를 놓친 운영자가 같은 ID로 다시 실행하면, 알림 대상은 지운 링크 기록에서 다시 나오고 처리 결과는 지운 것이 없는 한 줄이다. */
    @Test
    void 결과를_놓친_뒤_같은_ID로_다시_실행하면_알림_대상에_두_아티스트가_다시_나오고_처리_결과는_빈_한_줄이다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-lost-other@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");
        String id = UUID.randomUUID().toString();
        takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL");

        List<Map<String, String>> rerun = takedown(id, "YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(takedownResultRows(rerun))
                .as("처리 결과")
                .singleElement()
                .satisfies(row -> assertThat(row.get("link_id")).isNull());
        assertThat(rerun)
                .as("알림 대상")
                .filteredOn(row -> row.containsKey("deleted_at"))
                .extracting(row -> row.get("artist_id"))
                .containsExactlyInAnyOrder(
                        artist.getId().toString(), other.getId().toString());
    }

    /** d. 같은 ID에 다른 값을 넣으면 값을 잘못 옮긴 것이다. 되돌리고 아무것도 바꾸지 않는다. */
    @Test
    void 같은_ID에_다른_플랫폼_영상_대상을_넣으면_되돌리고_링크도_기록도_바뀌지_않는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-mismatch-other@example.com");
        String id = UUID.randomUUID().toString();
        takedown(id, "YOUTUBE", YOUTUBE_ID, artist.getId().toString());
        UUID otherVideo = insertRow(artist, "YOUTUBE", "AAAAAAAAA02", null, "다른 영상");
        UUID vimeo = insertRow(artist, "VIMEO", "76979871", null, "Vimeo 영상");
        UUID samePlace = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "다른 아티스트의 같은 영상");
        String recordedAt = takedownRecords("YOUTUBE", YOUTUBE_ID).get(0).get("recorded_at");

        List<List<String>> mismatches = List.of(
                List.of("YOUTUBE", "AAAAAAAAA02", artist.getId().toString()),
                List.of("VIMEO", "76979871", artist.getId().toString()),
                List.of("YOUTUBE", YOUTUBE_ID, "ALL"),
                List.of("YOUTUBE", YOUTUBE_ID, other.getId().toString()));
        for (List<String> values : mismatches) {
            List<String> echoes = new ArrayList<>();
            List<Map<String, String>> rows = PerformanceVideoLinkRunbookSql.takedown(
                    jdbcTemplate, id, values.get(0), values.get(1), values.get(2), echoes);

            assertThat(takedownResultRows(rows)).as("결과 줄 " + values).isEmpty();
            assertThat(echoes).as("안내 " + values).singleElement().asString().contains("다른 플랫폼·영상·대상으로 이미 기록돼 있다");
        }

        assertThat(ids()).as("남은 링크").containsExactlyInAnyOrder(otherVideo, vimeo, samePlace);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("기록 수")
                .isOne();
        assertThat(takedownRecords("YOUTUBE", YOUTUBE_ID)).singleElement().satisfies(row -> {
            assertThat(row.get("takedown_id")).isEqualTo(id);
            assertThat(row.get("artist_id")).isEqualTo(artist.getId().toString());
            assertThat(row.get("recorded_at")).isEqualTo(recordedAt);
        });
    }

    /** e. 대상이 아티스트가 아니면 기록이 남지 않아, 같은 ID로 맞는 대상을 넣어 다시 실행해도 막히지 않는다. */
    @Test
    void 아티스트가_아닌_대상은_기록을_남기지_않고_같은_ID로_맞는_대상을_넣어_다시_실행하면_성공한다() throws IOException {
        User partner = newUser(UserRole.EVENT_PARTNER, "runbook-wrong-target@example.com");
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "사칭 영상");
        String id = UUID.randomUUID().toString();
        List<String> echoes = new ArrayList<>();

        PerformanceVideoLinkRunbookSql.takedown(
                jdbcTemplate, id, "YOUTUBE", YOUTUBE_ID, partner.getId().toString(), echoes);

        assertThat(echoes).singleElement().asString().contains("기록하지 않았다");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("틀린 대상으로는 기록이 없다")
                .isZero();
        assertThat(ids()).containsExactly(link);

        List<Map<String, String>> corrected =
                takedown(id, "YOUTUBE", YOUTUBE_ID, artist.getId().toString());

        assertThat(takedownResultRows(corrected))
                .extracting(row -> row.get("link_id"))
                .containsExactly(link.toString());
        assertThat(ids()).isEmpty();
        assertThat(takedownRecords("YOUTUBE", YOUTUBE_ID))
                .extracting(row -> row.get("takedown_id"))
                .containsExactly(id);
    }

    /** f. 같은 ID의 앞선 실행이 아직 커밋되지 않았으면(끊긴 접속을 서버가 아직 모름) 재실행은 잠금 대기로 실패하고 아무것도 바꾸지 않는다. */
    @Test
    void 같은_ID의_앞선_실행이_아직_열려_있으면_재실행은_잠금_대기_초과로_실패하고_아무것도_바뀌지_않는다() throws Exception {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        String id = UUID.randomUUID().toString();
        List<Step> steps = PerformanceVideoLinkRunbookSql.takedownSteps();
        Map<String, String> variables = PerformanceVideoLinkRunbookSql.takedownVariables(
                id, "YOUTUBE", YOUTUBE_ID, artist.getId().toString());

        try (Connection holder = dataSource.getConnection();
                Connection operator = dataSource.getConnection();
                Statement holderStatement = holder.createStatement()) {
            holder.setAutoCommit(false);
            holderStatement.execute(
                    "INSERT INTO performance_video_link_takedowns (id, platform, video_id, artist_id, recorded_at)"
                            + " VALUES ('" + id + "', 'YOUTUBE', '" + YOUTUBE_ID + "', '" + artist.getId()
                            + "', now())");

            assertThat(failureState(() -> PerformanceVideoLinkRunbookSql.run(operator, steps, variables)))
                    .as("재실행의 잠금 대기 초과")
                    .isEqualTo("55P03");
            holder.rollback();
        }

        assertThat(ids()).as("재실행이 실패해 링크는 그대로").containsExactly(link);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("앞선 실행도 되돌려져 기록이 없다")
                .isZero();
        assertThat(takedownResultRows(
                        takedown(id, "YOUTUBE", YOUTUBE_ID, artist.getId().toString())))
                .as("새 접속의 재실행은 성공한다")
                .extracting(row -> row.get("link_id"))
                .containsExactly(link.toString());
    }

    @Test
    void 신고_처리_SQL_블록은_열린_트랜잭션을_1분에_끊고_같은_ID_기록을_충돌_없이_넣고_값이_같은지_가른다() throws IOException {
        String block = PerformanceVideoLinkRunbookSql.rawBlock("### 공연 영상 링크 신고 처리 SQL");

        assertThat(block)
                .contains("SET LOCAL idle_in_transaction_session_timeout = '1min';")
                .contains("ON CONFLICT (id) DO NOTHING")
                .contains("AS record_exists")
                .contains("AS same_record")
                .contains("\\if :same_record");
        assertThat(PerformanceVideoLinkRunbookSql.rawBlock("### 공연 영상 링크 신고 처리 ID 만들기"))
                .contains("SELECT gen_random_uuid() AS takedown_id");
    }

    @Test
    void 기록_찾기는_대상을_지정한_기록과_ALL_기록을_모두_시각_순으로_보여_준다() throws Exception {
        String targeted = takedownResultRows(
                        takedown("YOUTUBE", YOUTUBE_ID, artist.getId().toString()))
                .get(0)
                .get("takedown_id");
        String all = takedownResultRows(takedown("YOUTUBE", YOUTUBE_ID, "ALL"))
                .get(0)
                .get("takedown_id");

        List<Map<String, String>> records = takedownRecords("YOUTUBE", YOUTUBE_ID);

        assertThat(records)
                .extracting(row -> row.get("takedown_id") + "/" + row.get("artist_id"))
                .containsExactly(targeted + "/" + artist.getId(), all + "/null");
    }

    @Test
    void 기록_찾기는_형식이_틀린_플랫폼이나_영상_ID면_형식_확인에서_멈춘다() throws Exception {
        takedown("YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(takedownRecords("YOUTUBE", YOUTUBE_ID)).as("올바른 값").hasSize(1);
        assertThat(takedownRecords("youtube", YOUTUBE_ID)).as("소문자 플랫폼").isEmpty();
        assertThat(takedownRecords("YOUTUBE", "abcdefghi'j"))
                .as("작은따옴표가 든 영상 ID")
                .isEmpty();
        assertThat(takedownRecords("VIMEO", YOUTUBE_ID))
                .as("Vimeo인데 숫자가 아닌 영상 ID")
                .isEmpty();
        assertThat(takedownRecords("YOUTUBE", "")).as("빈 영상 ID").isEmpty();
    }

    @Test
    void 실패_표는_신고_처리_SQL의_COMMIT_중_끊김을_같은_ID로_다시_실행하라고_적고_새_ID와_다른_값의_ID는_막는다고_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String commitRow = failureRow(runbook, "| 공연 영상 링크 신고 처리 SQL의 `COMMIT` 중에 끊겨");
        String twiceRow = failureRow(runbook, "| 같은 신고를 두 번 처리하려 함 |");
        String mixedRow = failureRow(runbook, "| 신고 처리 ID를 다른 신고의 값과 함께 넣음 |");
        String externalRow = failureRow(runbook, "| 외부 계정 \"삭제 SQL\"의 `COMMIT` 중에 끊김");

        assertThat(commitRow)
                .contains("같은 신고 처리 ID로 다시 실행해도 된다")
                .contains("새 기록을 만들지 않고 첫 기록 시각으로 지우므로")
                .contains("다시 넣은 링크는 남는다")
                .contains("알림 대상도 다시 나온다")
                .contains("5초 뒤 잠금 대기로 실패하고")
                .contains("2분 뒤 새 쓰기 접속에서 접수 기록의 같은 ID와 같은 값으로 다시 실행");
        assertThat(twiceRow)
                .contains("새 ID를 만들면 새 기록 시각이 잡혀 첫 처리 뒤 다시 넣은 링크까지 지운다")
                .contains("신고 한 건에는 접수 때 만든 신고 처리 ID 하나만 쓴다");
        assertThat(mixedRow).contains("그 ID의 기록과 값이 달라 되돌리고 아무것도 바꾸지 않는다");
        assertThat(externalRow).contains("같은 연결 ID로 다시 실행해도 된다").contains("접수 기록의 연결 ID로 \"삭제 뒤 확인\"을 한다");
        assertThat(runbook.lines().filter(line -> line.contains("다시 실행해도 된다")).toList())
                .as("다시 실행해도 된다고 적은 줄은 같은 ID(신고 처리)나 같은 연결 ID(외부 계정)를 말한다")
                .isNotEmpty()
                .allMatch(line -> line.contains("신고 처리 ID로") || line.contains("같은 연결 ID로"));
        assertThat(runbook).doesNotContain("신고 처리 SQL은 기록 한 줄을 더 남기고").doesNotContain("다시 실행하면 안 된다. 다시 실행하면 새 기록 시각");
    }

    private static String failureRow(String runbook, String prefix) {
        return runbook.lines()
                .filter(line -> line.startsWith(prefix))
                .findFirst()
                .orElseThrow(() -> new AssertionError("실패 표에 줄이 없다: " + prefix));
    }

    @Test
    void 기록_찾기_절은_문의_처리의_둘째_조회가_0줄일_때_쓰고_다시_실행할지는_이_결과로_정하지_않는다고_적는다() throws IOException {
        String find = between(Files.readString(RUNBOOK), "### 공연 영상 링크 신고 처리 기록 찾기", "### 공연 영상 링크 알림 문구");

        assertThat(find)
                .contains("\"공연 영상 링크 문의 처리\"에서 둘째 조회가 0줄일 때 쓴다")
                .contains("읽기 전용 접속에서 한다")
                .contains("다시 실행은 접수 기록의 신고 처리 ID로 한다")
                .contains("`artist_id`가 빈 줄은 영상 전체 신고");
    }

    @Test
    void 신고_처리_SQL은_35일_넘은_기록을_지우고_35일_안의_기록은_남긴다() throws IOException {
        UUID old = insertTakedown("now() - interval '36 days'");
        UUID recent = insertTakedown("now() - interval '34 days'");

        takedown("YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(jdbcTemplate.queryForList("SELECT id FROM performance_video_link_takedowns", UUID.class))
                .contains(recent)
                .doesNotContain(old)
                .hasSize(2);
    }

    /** 신고 처리 한 번이 여러 아티스트의 링크를 지워도 만료 기록 정리는 트랜잭션당 한 번이라 100개까지다(ADR 01 15번 "경계"). */
    @Test
    void 신고_처리_SQL이_여러_아티스트의_링크를_지워도_만료_기록은_100개까지만_지운다() throws IOException {
        User other = newUser(UserRole.ARTIST, "takedown-cleanup-other@example.com");
        User bystander = newUser(UserRole.ARTIST, "takedown-cleanup-bystander@example.com");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");
        insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");
        insertExpiredRecords(bystander, 150);

        takedown("YOUTUBE", YOUTUBE_ID, "ALL");

        assertThat(linkRows(artist) + linkRows(other)).as("신고 처리가 지운 뒤 남은 링크").isZero();
        assertThat(expiredRecords()).as("한 트랜잭션이 지우고 남은 만료 기록").isEqualTo(50);
    }

    @Test
    void 롤백_중_만료_정리_SQL은_34일보다_오래된_두_표_기록을_지우고_34일_안_기록은_남긴다() throws IOException {
        UUID oldDeletion = insertDeletionRecord(artist, "now() - interval '34 days 1 hour'");
        UUID recentDeletion = insertDeletionRecord(artist, "now() - interval '33 days 23 hours'");
        UUID oldTakedown = insertTakedown("now() - interval '34 days 1 hour'");
        UUID recentTakedown = insertTakedown("now() - interval '33 days 23 hours'");

        PerformanceVideoLinkRunbookSql.expiredCleanup(jdbcTemplate);

        assertThat(jdbcTemplate.queryForList("SELECT id FROM performance_video_link_deletions", UUID.class))
                .as("지운 링크 기록")
                .containsExactly(recentDeletion)
                .doesNotContain(oldDeletion);
        assertThat(jdbcTemplate.queryForList("SELECT id FROM performance_video_link_takedowns", UUID.class))
                .as("신고 처리 기록")
                .containsExactly(recentTakedown)
                .doesNotContain(oldTakedown);
    }

    @Test
    void 롤백_중_만료_정리_SQL은_다른_트랜잭션이_잡은_만료_기록을_기다리지_않고_건너뛴다() throws Exception {
        UUID lockedDeletion = insertDeletionRecord(artist, "now() - interval '40 days'");
        UUID freeDeletion = insertDeletionRecord(artist, "now() - interval '40 days'");
        UUID lockedTakedown = insertTakedown("now() - interval '40 days'");
        UUID freeTakedown = insertTakedown("now() - interval '40 days'");

        try (Connection holder = dataSource.getConnection();
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute(
                    "SELECT 1 FROM performance_video_link_deletions WHERE id = '" + lockedDeletion + "' FOR UPDATE");
            statement.execute(
                    "SELECT 1 FROM performance_video_link_takedowns WHERE id = '" + lockedTakedown + "' FOR UPDATE");
            Instant start = Instant.now();

            PerformanceVideoLinkRunbookSql.expiredCleanup(jdbcTemplate);

            assertThat(Duration.between(start, Instant.now())).as("정리에 걸린 시간").isLessThan(Duration.ofSeconds(2));
            holder.rollback();
        }

        assertThat(jdbcTemplate.queryForList("SELECT id FROM performance_video_link_deletions", UUID.class))
                .as("지운 링크 기록")
                .containsExactly(lockedDeletion)
                .doesNotContain(freeDeletion);
        assertThat(jdbcTemplate.queryForList("SELECT id FROM performance_video_link_takedowns", UUID.class))
                .as("신고 처리 기록")
                .containsExactly(lockedTakedown)
                .doesNotContain(freeTakedown);
    }

    @Test
    void 신고_처리_SQL이_잠금_대기_초과로_실패하면_ROLLBACK_없이_다시_돌리면_실패하고_ROLLBACK_뒤에는_성공한다() throws Exception {
        List<Step> steps = PerformanceVideoLinkRunbookSql.takedownSteps();
        Map<String, String> variables = PerformanceVideoLinkRunbookSql.takedownVariables(
                "YOUTUBE", YOUTUBE_ID, artist.getId().toString());

        try (Connection holder = dataSource.getConnection();
                Connection operator = dataSource.getConnection();
                Statement holderStatement = holder.createStatement();
                Statement operatorStatement = operator.createStatement()) {
            holder.setAutoCommit(false);
            holderStatement.execute("LOCK TABLE performance_video_links IN ACCESS EXCLUSIVE MODE");

            assertThat(failureState(() -> PerformanceVideoLinkRunbookSql.runInSession(operator, steps, variables)))
                    .as("잠금 대기 초과")
                    .isEqualTo("55P03");
            holder.rollback();
            assertThat(failureState(() -> PerformanceVideoLinkRunbookSql.runInSession(operator, steps, variables)))
                    .as("ROLLBACK 없이 그대로 다시 붙여 넣은 실행")
                    .isEqualTo("25P02");

            operatorStatement.execute("ROLLBACK");
            PerformanceVideoLinkRunbookSql.runInSession(operator, steps, variables);
        }

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("ROLLBACK 뒤 다시 실행해 남은 신고 처리 기록")
                .isOne();
    }

    private interface SqlRun {
        void run() throws SQLException;
    }

    private static String failureState(SqlRun run) {
        try {
            run.run();
        } catch (SQLException e) {
            return e.getSQLState();
        }
        return "(실패하지 않았다)";
    }

    @Test
    void BEGIN이_든_공연_영상_링크_절과_외부_계정_삭제_SQL_절은_실패_뒤_Ctrl_D로_접속을_끝내고_새_접속에서_다시_실행하라고_적고_ROLLBACK_재시도_안내는_없다()
            throws IOException {
        String runbook = Files.readString(RUNBOOK);
        Matcher headings = Pattern.compile("(?m)^#{2,3} .*$").matcher(runbook);
        List<Integer> starts = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        while (headings.find()) {
            starts.add(headings.start());
            titles.add(headings.group());
        }
        List<String> checked = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (int index = 0; index < titles.size(); index++) {
            String title = titles.get(index);
            if (!title.startsWith("### 공연 영상 링크") && !title.equals("## 삭제 SQL")) {
                continue;
            }
            int end = index + 1 < starts.size() ? starts.get(index + 1) : runbook.length();
            String section = runbook.substring(starts.get(index), end);
            if (!section.contains("BEGIN;")) {
                continue;
            }
            checked.add(title);
            if (!section.contains("Ctrl-D") || !section.contains("새 접속")) {
                missing.add(title);
            }
        }

        assertThat(checked)
                .as("BEGIN이 든 절")
                .containsExactly("## 삭제 SQL", "### 공연 영상 링크 신고 처리 SQL", "### 공연 영상 링크 기록 만료 정리(앱 롤백 중)");
        assertThat(missing).as("Ctrl-D와 새 접속 안내가 없는 절").isEmpty();
        assertThat(runbook).as("ROLLBACK 문장으로 다시 시도하라는 안내").doesNotContain("`ROLLBACK;`");
        assertThat(between(runbook, "## 접속과 값 넣기", "## 접수 창구"))
                .as("접속과 값 넣기의 실패 모드 표 머리")
                .contains("| 경우 | 결과 | 할 일 |");
    }

    @Test
    void 롤백_중_만료_정리_절은_하루_한_번_실행하고_새_앱을_배포하면_멈춘다고_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String section = runbook.substring(runbook.indexOf("### 공연 영상 링크 기록 만료 정리(앱 롤백 중)"));

        assertThat(section).contains("앱을 되돌린 날부터 하루 한 번 실행한다").contains("새 앱을 다시 배포하면 예약 정리가 이어받으므로 멈춘다");
    }

    /** 정리 트리거가 이 삽입에서 돌지 않게 트리거를 끈 트랜잭션에서 지운 링크 기록을 넣는다. */
    private UUID insertDeletionRecord(User owner, String deletedAtSql) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at) VALUES (?, ?, "
                            + deletedAtSql + ")",
                    id,
                    owner.getId());
        });
        return id;
    }

    /** 정리 트리거가 이 삽입에서 돌지 않게, 트리거를 끈 트랜잭션에서 만료 기록을 넣는다. */
    private void insertExpiredRecords(User owner, int count) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_deletions (id, artist_id, deleted_at)"
                            + " SELECT gen_random_uuid(), ?, now() - interval '40 days' - n * interval '1 second'"
                            + " FROM generate_series(1, ?) AS n",
                    owner.getId(),
                    count);
        });
    }

    private long expiredRecords() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE deleted_at < now() - interval '35 days'",
                Long.class);
    }

    @Test
    void 대상을_ALL로_준_신고_처리_SQL은_탈퇴와_링크와_만료_기록을_엇갈려_잡아도_교착_없이_둘_다_성공한다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        insertExpiredTakedown(artist);

        List<String> failures = takedownWhileWithdrawing(PerformanceVideoLinkRunbookSql.takedownSteps(), artist);

        assertThat(failures).as("교착이나 잠금 시간 초과로 실패한 연결").isEmpty();
        assertThat(ids()).as("남은 링크").isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_takedowns WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .as("탈퇴한 아티스트의 신고 처리 기록")
                .isZero();
    }

    @Test
    void 만료_기록_정리를_앞에_둔_옛_신고_처리_SQL은_같은_순서에서_교착한다() throws Exception {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        insertExpiredTakedown(artist);

        List<String> failures = takedownWhileWithdrawing(oldTakedownSteps(), artist);

        assertThat(failures).as("옛 SQL의 실패").anyMatch(failure -> failure.endsWith("40P01"));
    }

    @Test
    void 신고_처리_SQL에_없는_아티스트_ID를_넣으면_결과_줄도_기록도_링크_삭제도_없다() throws IOException {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        List<Map<String, String>> rows =
                takedown("YOUTUBE", YOUTUBE_ID, UUID.randomUUID().toString());

        assertThat(takedownResultRows(rows)).as("처리 결과 줄").isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("신고 처리 기록")
                .isZero();
        assertThat(ids()).as("남은 링크").containsExactly(link);
    }

    @Test
    void 신고_처리_SQL의_대상_ID가_행사_담당자_계정이면_결과_줄도_기록도_링크_삭제도_없다() throws IOException {
        User partner = newUser(UserRole.EVENT_PARTNER, "runbook-partner@example.com");
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        List<Map<String, String>> rows =
                takedown("YOUTUBE", YOUTUBE_ID, partner.getId().toString());

        assertThat(rows).as("첫 결과는 대상 계정의 역할을 보여 준다").anyMatch(row -> "EVENT_PARTNER".equals(row.get("role")));
        assertThat(takedownResultRows(rows)).as("처리 결과 줄").isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("신고 처리 기록")
                .isZero();
        assertThat(ids()).as("남은 링크").containsExactly(link);
    }

    @Test
    void Vimeo_영상도_플랫폼과_영상_ID로_찾는다() throws IOException {
        UUID vimeo = insertRow(artist, "VIMEO", "76979871", "abcdef1234", "Vimeo 영상");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "YouTube 영상");

        assertThat(lookup("VIMEO", "76979871")).extracting(row -> row.get("id")).containsExactly(vimeo.toString());
    }

    @Test
    void 공연_영상_링크_절의_값은_prompt로_받고_슬래시_명령_줄에는_줄_끝_주석이_없고_새_두_블록도_이_절_안이다() throws IOException {
        String section = section();
        assertThat(section)
                .as("신고 처리 SQL 블록도 이 절 안이다")
                .contains("\\prompt '사칭 대상 아티스트 ID(영상 전체면 ALL): ' target_artist_id")
                .contains("\\prompt '신고 처리 ID(takedown_id): ' takedown_id");
        List<String> offending = section.lines()
                .filter(line -> line.stripLeading().startsWith("\\") && line.contains("--"))
                .toList();

        assertThat(section.lines().filter(line -> line.stripLeading().startsWith("\\prompt ")))
                .hasSizeGreaterThanOrEqualTo(8);
        assertThat(section.lines()
                        .filter(line -> line.stripLeading().startsWith("\\unset "))
                        .toList())
                .as("받을 변수마다 \\prompt 앞의 \\unset 한 줄(변수 하나씩)")
                .hasSameSizeAs(section.lines()
                        .filter(line -> line.stripLeading().startsWith("\\prompt "))
                        .toList())
                .allMatch(line -> line.strip().matches("^\\\\unset \\w+$"));
        assertThat(section.lines().filter(line -> line.startsWith("\\set")))
                .as("\\set 줄은 ON_ERROR_STOP과, \\gset 앞에서 판단 변수를 false로 두는 줄뿐이다")
                .allMatch(line -> line.equals("\\set ON_ERROR_STOP on") || line.matches("^\\\\set [a-z_]+ false$"));
        assertThat(offending).isEmpty();
    }

    @Test
    void 찾기와_신고_처리_SQL은_값을_문장에_붙이지_않고_bind_줄로_넘긴다() throws IOException {
        String lookup = PerformanceVideoLinkRunbookSql.rawBlock("### 공연 영상 링크 찾기");
        String takedown = PerformanceVideoLinkRunbookSql.rawBlock("### 공연 영상 링크 신고 처리 SQL");

        assertThat(lookup).doesNotContain(":'platform'", ":'video_id'").contains("\\bind :platform :video_id \\g");
        assertThat(takedown)
                .doesNotContain(":'platform'", ":'video_id'", ":'target_artist_id'")
                .contains("\\bind :target_artist_id \\g")
                .contains("\\bind :takedown_id :platform :video_id :target_artist_id \\gset")
                .contains("\\bind :takedown_id :platform :video_id :target_artist_id \\g");
    }

    @Test
    void 제목이_공연_영상_링크로_시작하는_모든_절의_코드_블록에는_값을_문장에_붙이는_psql_변수_꼴이_없다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        Matcher headings = Pattern.compile("(?m)^#{2,3} .*$").matcher(runbook);
        List<Integer> starts = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        while (headings.find()) {
            starts.add(headings.start());
            titles.add(headings.group());
        }
        Pattern pasted = Pattern.compile(":'[a-z_]+'");
        List<String> offending = new ArrayList<>();
        int checked = 0;
        for (int index = 0; index < titles.size(); index++) {
            if (!titles.get(index).startsWith("### 공연 영상 링크")) {
                continue;
            }
            checked++;
            int end = index + 1 < starts.size() ? starts.get(index + 1) : runbook.length();
            Matcher codeBlocks = Pattern.compile("(?s)```.*?```").matcher(runbook.substring(starts.get(index), end));
            while (codeBlocks.find()) {
                Matcher found = pasted.matcher(codeBlocks.group());
                while (found.find()) {
                    offending.add(titles.get(index) + " " + found.group());
                }
            }
        }

        assertThat(checked).as("제목이 '공연 영상 링크'로 시작하는 절 수").isGreaterThanOrEqualTo(6);
        assertThat(offending).as("값을 문장에 붙이는 `:'이름'` 꼴(\\bind로 넘겨야 한다)").isEmpty();
    }

    @Test
    void 신고_처리_SQL의_takedown_id는_psql_변수로_넘기고_값을_문장에_붙이지_않는다() throws IOException {
        assertThat(PerformanceVideoLinkRunbookSql.rawBlock("### 공연 영상 링크 신고 처리 SQL"))
                .contains("WHERE id = $1::uuid")
                .contains("\\bind :takedown_id \\g")
                .contains("\\bind :takedown_id :platform :video_id :target_artist_id \\g")
                .doesNotContain(":'takedown_id'");
    }

    @Test
    void 신고_처리_SQL_블록은_대상_users_행을_먼저_잠그고_링크_표를_잠근_뒤_신고_처리_기록을_쓴다() throws IOException {
        String sql = block(TAKEDOWN_BLOCK, "공연 영상 링크 신고 처리 SQL");

        int users = sql.indexOf("FROM users");
        int lock = sql.indexOf("LOCK TABLE performance_video_links");
        assertThat(users).as("users 행 읽기").isNotNegative();
        assertThat(sql.indexOf("FOR SHARE")).as("users 행 FOR SHARE").isGreaterThan(users);
        assertThat(sql.indexOf("FOR SHARE")).isLessThan(lock);
        assertThat(lock).as("LOCK TABLE performance_video_links").isNotNegative();
        assertThat(lock).isLessThan(sql.indexOf("DELETE FROM performance_video_link_takedowns"));
        assertThat(lock).isLessThan(sql.indexOf("INSERT INTO performance_video_link_takedowns"));
    }

    @Test
    void 신고_처리_절은_결과가_언제나_한_줄_이상이라고_적지_않고_탈퇴한_대상은_0줄이라고_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String takedown = between(runbook, "### 공연 영상 링크 신고 처리 SQL", "### 공연 영상 링크 신고 처리 기록 찾기");

        assertThat(takedown)
                .doesNotContain("결과는 언제나 한 줄 이상이다")
                .contains("`role`이 `ARTIST`이고 `status`가 `WITHDRAWN`이면 대상 아티스트가 이미 탈퇴했다")
                .contains("대상 아티스트의 `users` 행, 링크 표, 기록 표 순으로 잠근다");
    }

    @Test
    void 신고_처리_절은_대상이_아티스트가_아니거나_없으면_대상_재확인으로_적고_처리_완료로_회신하지_않는다고_적는다() throws IOException {
        String takedown = between(Files.readString(RUNBOOK), "### 공연 영상 링크 신고 처리 SQL", "### 공연 영상 링크 신고 처리 기록 찾기");

        assertThat(takedown)
                .contains("`role`이 `ARTIST`가 아니면 사칭 대상을 잘못 특정했다")
                .contains("처리 완료로 회신하지 않는다")
                .contains("\"대상 재확인\"");
    }

    @Test
    void 신고_처리_절은_2분_뒤_새_접속에서_같은_네_값으로_다시_실행하고_DB가_추가_트랜잭션을_1분_안으로_묶는다고_적는다() throws IOException {
        String takedown = between(Files.readString(RUNBOOK), "### 공연 영상 링크 신고 처리 SQL", "### 공연 영상 링크 신고 처리 기록 찾기");

        assertThat(takedown)
                .contains("2분 뒤 새 접속에서 같은 네 값으로 한 번 더 실행한다")
                .contains("DB가 추가 트랜잭션을 1분 안으로 묶으므로")
                .contains("2분 뒤 실행이 남은 줄을 지운다");
    }

    @Test
    void 처리_순서_2단계는_YouTube_영상은_조회_결과와_상관없이_신고_처리_SQL을_실행하고_두_절을_마친_뒤에만_회신한다고_적는다() throws IOException {
        String step2 = between(Files.readString(RUNBOOK), "2. 신고된 링크의 종류로", "\n3. ");

        assertThat(step2)
                .contains("조회 결과와 상관없이")
                .contains("\"공연 영상 링크 신고 처리 SQL\"")
                .contains("두 절을 모두 마친 뒤에만 회신한다")
                .doesNotContain("둘 다 0줄일 때만 회신하고 끝낸다")
                .contains("Vimeo 영상 링크: 외부 계정 연결에는 Vimeo가 없다. 바로 아래 \"공연 영상 링크\" 절로 간다");
    }

    @Test
    void 영상_링크_절_끝은_여기서_회신하지_않고_신고_처리_SQL을_실행한다고_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String video = between(runbook, "### 영상 링크", "## 삭제 SQL");

        assertThat(video)
                .contains("여기서 회신하지 않는다")
                .contains("\"공연 영상 링크 신고 처리 SQL\"")
                .doesNotContain("0줄인지 확인한 뒤 회신하고 끝낸다");
    }

    @Test
    void 공연_영상_링크_찾기_절은_0줄로_회신하고_끝내는_분기와_복원_뒤_재조회_단계가_없다고_적고_옛_제목은_없다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String lookup = between(runbook, "### 공연 영상 링크 찾기", "### 공연 영상 링크 신고 처리 SQL");

        assertThat(lookup).contains("0줄로 회신하고 끝내는 분기는 없다").contains("표 복원 뒤 신고를 다시 조회하는 단계도 없다");
        assertThat(runbook)
                .doesNotContain("### 공연 영상 링크 삭제 SQL")
                .doesNotContain("### 공연 영상 링크 신고 처리 기록\n")
                .contains("### 공연 영상 링크 신고 처리 기록 찾기\n");
    }

    @Test
    void 신고_처리_SQL_절은_형식_확인이_거짓이면_아무것도_실행하지_않고_대상_ID는_UUID_모양만_받는다고_적는다() throws IOException {
        String takedown = between(Files.readString(RUNBOOK), "### 공연 영상 링크 신고 처리 SQL", "### 공연 영상 링크 신고 처리 기록 찾기");

        assertThat(takedown)
                .contains("첫 문장이 찾기와 같은 모양과 신고 처리 ID·대상 아티스트 ID의 UUID 모양을 확인한다(`input_ok`). 거짓이면 아무것도 실행하지 않는다")
                .contains("형식 확인은 `ALL`과 16진수 소문자·`-`로 된 36자(`8-4-4-4-12`)만 받는다")
                .contains("빈 값은 형식 확인에서 거절한다")
                .contains("\\if :input_ok");
    }

    @Test
    void 신고_처리_SQL의_대상_계정_조회는_psql_변수를_쓰고_값을_붙여_넣는_SQL이_runbook에_없다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String block = PerformanceVideoLinkRunbookSql.rawBlock("### 공연 영상 링크 신고 처리 SQL");

        assertThat(block)
                .contains("WHERE id = NULLIF($1::text, 'ALL')::uuid")
                .contains("\\bind :target_artist_id \\g")
                .doesNotContain(":'target_artist_id'");
        assertThat(runbook).doesNotContain("WHERE id = '<");
    }

    @Test
    void 사칭은_대상_아티스트_줄만_지운다고_적는다() throws IOException {
        assertThat(section())
                .contains("그 주소의 아티스트 ID를 `target_artist_id`에 넣는다")
                .contains("그 아티스트의 줄만 지워지고 다른 줄은 남는다")
                .contains("24시간 안에 대상을 특정하지 못하면 `target_artist_id`에 `ALL`을 넣고");
    }

    @Test
    void 공연_영상_링크_찾기는_API_주소_해석을_링크하고_경로_없는_v와_퍼센트_인코딩_푸는_법을_적는다() throws IOException {
        String lookup = between(Files.readString(RUNBOOK), "### 공연 영상 링크 찾기", "```sql");

        assertThat(lookup)
                .contains("(../api/17_performance_video_links.md#21-주소-해석)")
                .contains("`https://youtube.com/?v=<영상 ID>`")
                .contains("퍼센트 인코딩을 푼다")
                .contains("`v=dQw4w9WgXc%51`은 `dQw4w9WgXcQ`다");
        assertThat(Files.readString(Paths.get("../docs/api/17_performance_video_links.md")))
                .as("링크한 계약 절")
                .contains("### 2.1 주소 해석");
    }

    @Test
    void 공연_영상_링크_찾기는_쿼리_이름도_퍼센트_인코딩을_풀고_퍼센트76을_v로_읽는다고_적는다() throws IOException {
        String lookup = between(Files.readString(RUNBOOK), "### 공연 영상 링크 찾기", "```sql");

        assertThat(lookup).contains("`=` 앞의 이름도 퍼센트 인코딩을 푼 뒤 비교하고").contains("`?%76=<영상 ID>`의 `%76`은 `v`다");
    }

    @Test
    void 신고_처리_절은_링크를_지웠든_안_지웠든_2분_뒤_같은_네_값으로_다시_실행하고_빈_한_줄이면_끝났다고_적는다() throws IOException {
        String takedown = between(Files.readString(RUNBOOK), "### 공연 영상 링크 신고 처리 SQL", "### 공연 영상 링크 신고 처리 기록 찾기");

        assertThat(takedown)
                .contains("링크를 지웠든 안 지웠든 2분 뒤 새 쓰기 접속에서 같은 네 값으로 다시 실행한다")
                .contains("처리 결과가 `link_id` 빈 한 줄이면 끝났다")
                .contains("알림 대상 모두에게 알렸는지 확인하고 신고자에게 회신한다");
    }

    @Test
    void 신고_처리_뒤_확인_절은_없고_대상_탈퇴_분기는_신고_처리_절이_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String takedown = between(runbook, "### 공연 영상 링크 신고 처리 SQL", "### 공연 영상 링크 신고 처리 기록 찾기");

        assertThat(runbook).doesNotContain("### 공연 영상 링크 신고 처리 뒤 확인").doesNotContain("\"신고 처리 뒤 확인\"");
        assertThat(takedown)
                .contains("`status`가 `WITHDRAWN`이면 대상 아티스트가 이미 탈퇴했다")
                .contains("2분 뒤 다시 실행 전에 탈퇴한 경우도 같다")
                .contains("\"대상 탈퇴\"");
    }

    /** 2분 뒤 같은 ID로 다시 실행하기 전에 대상이 탈퇴하면, 탈퇴 트리거가 그 기록을 지워 재실행은 기록하지 않고 아무것도 내지 않는다. */
    @Test
    void 대상을_지정한_신고_처리_뒤_대상이_탈퇴하면_같은_ID_재실행은_기록하지_않았다고_알리고_결과_줄이_없다() throws IOException {
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "사칭 영상");
        String id = UUID.randomUUID().toString();
        takedown(id, "YOUTUBE", YOUTUBE_ID, artist.getId().toString());

        changeStatus(artist, "WITHDRAWN");
        List<String> echoes = new ArrayList<>();
        List<Map<String, String>> rerun = PerformanceVideoLinkRunbookSql.takedown(
                jdbcTemplate, id, "YOUTUBE", YOUTUBE_ID, artist.getId().toString(), echoes);

        assertThat(takedownResultRows(rerun)).as("재실행의 처리 결과").isEmpty();
        assertThat(rerun)
                .as("첫 결과(대상 계정)는 탈퇴 상태다")
                .extracting(row -> row.get("status"))
                .containsExactly("WITHDRAWN");
        assertThat(echoes).singleElement().asString().contains("기록하지 않았다");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("탈퇴 트리거가 지운 기록")
                .isZero();
    }

    /** psql은 형식 확인(input_ok)이 거짓이면 \if 안의 문장을 모두 건너뛴다. 값이 DB 변환·제약에 닿기 전에 멈춘다. */
    @Test
    void 형식이_틀린_영상_ID나_대상_ID는_형식_확인에서_멈춰_링크도_신고_처리_기록도_바뀌지_않는다() throws IOException {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        assertThat(takedown("YOUTUBE", "abcdefghi'j", "ALL"))
                .as("작은따옴표가 든 11자 영상 ID")
                .isEmpty();
        assertThat(takedown("YOUTUBE", "x'); DELETE FROM performance_video_links;--", "ALL"))
                .as("SQL을 끼운 영상 ID")
                .isEmpty();
        assertThat(takedown("YOUTUBE", YOUTUBE_ID, "not-a-uuid"))
                .as("UUID가 아닌 대상 ID")
                .isEmpty();
        assertThat(takedown("YOUTUBE", YOUTUBE_ID, artist.getId().toString().toUpperCase()))
                .as("대문자 UUID")
                .isEmpty();
        assertThat(takedown("YOUTUBE", YOUTUBE_ID, ""))
                .as("빈 대상 ID는 영상 전체로 넓어지지 않는다")
                .isEmpty();
        assertThat(takedown("YOUTUBE", YOUTUBE_ID, "all")).as("소문자 all").isEmpty();

        assertThat(ids()).as("남은 링크").containsExactly(link);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("신고 처리 기록")
                .isZero();
    }

    /** 신고 처리 SQL의 첫 결과(대상 아티스트의 id, status)를 빼고 처리 결과 줄만 남긴다. */
    private static List<Map<String, String>> takedownResultRows(List<Map<String, String>> rows) {
        return rows.stream().filter(row -> row.containsKey("takedown_id")).toList();
    }

    /** 다른 연결이 이 조각이 든 문장으로 잠금을 기다릴 때까지 기다린다. */
    private void awaitLockWait(String queryFragment) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    private static String between(String text, String startMarker, String endMarker) {
        int start = text.indexOf(startMarker);
        assertThat(start).as("'" + startMarker + "'").isNotNegative();
        int end = text.indexOf(endMarker, start + startMarker.length());
        assertThat(end).as("'" + startMarker + "' 뒤의 '" + endMarker + "'").isPositive();
        return text.substring(start, end);
    }

    private static String section() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        int start = runbook.indexOf("## 공연 영상 링크");
        assertThat(start).as("runbook의 '## 공연 영상 링크' 절").isNotNegative();
        int next = runbook.indexOf("\n## ", start + 1);
        return next < 0 ? runbook.substring(start) : runbook.substring(start, next);
    }

    private List<Map<String, String>> lookup(String platform, String videoId) throws IOException {
        return PerformanceVideoLinkRunbookSql.lookup(jdbcTemplate, platform, videoId);
    }

    /** runbook "공연 영상 링크 신고 처리 SQL" 절의 SQL을 새 신고 처리 ID와 세 값으로 돌린다. 영상 전체가 대상이면 "ALL"이다. */
    private List<Map<String, String>> takedown(String platform, String videoId, String targetArtistId)
            throws IOException {
        return PerformanceVideoLinkRunbookSql.takedown(jdbcTemplate, platform, videoId, targetArtistId);
    }

    /** 접수 기록의 신고 처리 ID와 같은 네 값으로 돌린다(재실행). */
    private List<Map<String, String>> takedown(
            String takedownId, String platform, String videoId, String targetArtistId) throws IOException {
        return PerformanceVideoLinkRunbookSql.takedown(jdbcTemplate, takedownId, platform, videoId, targetArtistId);
    }

    /** runbook "공연 영상 링크 신고 처리 기록 찾기" 절의 SQL을 플랫폼과 영상 ID로 돌린다. */
    private List<Map<String, String>> takedownRecords(String platform, String videoId) throws IOException {
        return PerformanceVideoLinkRunbookSql.takedownRecords(jdbcTemplate, platform, videoId);
    }

    private UUID insertLinkCreatedAt(User owner, String videoId, String createdAtSql) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)"
                        + " VALUES (gen_random_uuid(), ?, 'YOUTUBE', ?, '영상', " + createdAtSql + ") RETURNING id",
                UUID.class,
                owner.getId(),
                videoId);
    }

    /** 그 아티스트를 대상으로 한 36일 지난 신고 처리 기록을 넣는다(탈퇴 트리거가 지우는 기록). */
    private void insertExpiredTakedown(User target) {
        jdbcTemplate.update(
                "INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                        + " VALUES ('YOUTUBE', 'AAAAAAAAA01', ?, now() - interval '36 days')",
                target.getId());
    }

    /**
     * 신고 처리 SQL을 링크 삭제 문장({@code WITH t AS}) 앞 단계까지 한 연결에서 돌린 뒤, 다른 연결에서 {@code target}을 탈퇴시키고(잠금을 기다리거나 끝날
     * 때까지), 나머지를 돌린다. 앞부분에서 만료 기록을 잡는 구현은 탈퇴가 링크를 지운 뒤 그 기록을 기다리는 사이 링크를 기다리게 된다. 실패한 연결의
     * SQLState를 "신고 처리 40P01"처럼 모아 돌려준다.
     */
    private List<String> takedownWhileWithdrawing(List<Step> steps, User target) throws Exception {
        int cut = IntStream.range(0, steps.size())
                .filter(index -> steps.get(index).sql().contains("WITH t AS"))
                .findFirst()
                .orElse(-1);
        assertThat(cut).as("링크 삭제 문장").isPositive();
        Map<String, String> variables =
                new HashMap<>(PerformanceVideoLinkRunbookSql.takedownVariables("YOUTUBE", YOUTUBE_ID, "ALL"));
        List<String> failures = new CopyOnWriteArrayList<>();
        try (Connection takedown = dataSource.getConnection()) {
            PerformanceVideoLinkRunbookSql.runContinuing(takedown, steps.subList(0, cut), variables);
            Future<?> withdrawal = executor.submit(() -> {
                String state = sqlState(() -> changeStatus(target, "WITHDRAWN"));
                if (!"OK".equals(state)) {
                    failures.add("탈퇴 " + state);
                }
            });
            awaitLockWaitOrDone("UPDATE users", withdrawal);
            try {
                PerformanceVideoLinkRunbookSql.runContinuing(takedown, steps.subList(cut, steps.size()), variables);
            } catch (SQLException e) {
                failures.add("신고 처리 " + e.getSQLState());
            }
            withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
        return failures;
    }

    /** 만료 기록 정리를 링크 삭제 앞에 두었던 옛 runbook의 신고 처리 SQL(지금 runbook과 같은 `\bind` 꼴). 교착을 재현하는 용도다. */
    private static List<Step> oldTakedownSteps() {
        return PerformanceVideoLinkRunbookSql.steps("""
                BEGIN;
                SET LOCAL lock_timeout = '5s';
                SELECT id, status FROM users
                WHERE id = NULLIF($1::text, 'ALL')::uuid
                FOR SHARE
                \\bind :target_artist_id \\g
                LOCK TABLE performance_video_links IN ROW EXCLUSIVE MODE;
                DELETE FROM performance_video_link_takedowns
                WHERE recorded_at < now() - interval '35 days';
                WITH t AS (
                    INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)
                    SELECT $1::text, $2::text, NULLIF($3::text, 'ALL')::uuid, now()
                    WHERE NOT EXISTS (
                        SELECT 1 FROM users
                        WHERE id = NULLIF($3::text, 'ALL')::uuid AND status = 'WITHDRAWN')
                    RETURNING id, platform, video_id, artist_id, recorded_at
                ), d AS (
                    DELETE FROM performance_video_links l
                    USING t
                    WHERE l.platform = t.platform
                      AND l.video_id = t.video_id
                      AND (t.artist_id IS NULL OR l.artist_id = t.artist_id)
                      AND l.created_at <= t.recorded_at
                    RETURNING l.id, l.artist_id, l.title
                )
                SELECT t.id AS takedown_id, t.recorded_at, d.id AS link_id, d.artist_id, d.title
                FROM t LEFT JOIN d ON true
                \\bind :platform :video_id :target_artist_id \\g
                COMMIT;
                """);
    }

    private UUID insertTakedown(String recordedAtSql) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO performance_video_link_takedowns (platform, video_id, recorded_at)"
                        + " VALUES ('YOUTUBE', 'AAAAAAAAA01', " + recordedAtSql + ") RETURNING id",
                UUID.class);
    }

    /** runbook SQL을 psql처럼 한 연결에서 돌린다. */
    void runScript(String sql) {
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            } catch (SQLException e) {
                // BEGIN 뒤에 실패하면 서버 쪽 트랜잭션이 열린 채라, 풀로 돌려보내기 전에 되돌린다(운영자가 psql에서 하는 ROLLBACK)
                try (Statement rollback = connection.createStatement()) {
                    rollback.execute("ROLLBACK");
                }
                throw e;
            }
            return null;
        });
    }

    /** 문서의 sql 블록에서 psql 메타 명령({@code \set ...})을 뺀다. JDBC에는 없다. */
    private static String block(Pattern pattern, String heading) throws IOException {
        Matcher block = pattern.matcher(Files.readString(RUNBOOK));
        assertThat(block.find())
                .as("runbook에 '### " + heading + "' 아래 sql 블록이 있다")
                .isTrue();
        return block.group(1)
                .lines()
                .filter(line -> !line.startsWith("\\"))
                .reduce("", (all, line) -> all + line + "\n");
    }

    private List<UUID> ids() {
        return jdbcTemplate.queryForList("SELECT id FROM performance_video_links", UUID.class);
    }
}
