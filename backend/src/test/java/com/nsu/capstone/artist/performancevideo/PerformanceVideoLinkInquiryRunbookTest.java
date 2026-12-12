package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 17 §9 "runbook": runbook "공연 영상 링크 문의 처리" 절의 조회 SQL을 실제 PostgreSQL에서 돌린다. `\prompt` 줄은 빼고, `$1::text`에
 * 시험 이메일을 매개변수로 넣고, `\bind :artist_email \g` 줄을 문장의 끝으로 본다. 문서 검사도 함께 한다.
 *
 * <p>Gradle은 runbook(.md)을 테스트 입력으로 알지 못한다. runbook만 고쳤을 때는
 * {@code ./gradlew cleanTest test --tests '*PerformanceVideoLinkInquiryRunbookTest'}로 강제로 돌린다.
 */
class PerformanceVideoLinkInquiryRunbookTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/external_account_takedown.md");
    private static final String HEADING = "### 공연 영상 링크 문의 처리";
    private static final String VIDEO_A = "AAAAAAAAA01";
    private static final String VIDEO_B = "AAAAAAAAA02";

    @Autowired
    PlatformTransactionManager transactionManager;

    /** 이 클래스가 넣은 지운 링크 기록은 정리 트리거가 지우지 않는 만료 기록도 있어 직접 지운다. */
    @AfterEach
    void deleteRecords() {
        jdbcTemplate.update("DELETE FROM performance_video_link_deletions");
    }

    @Test
    void 첫_조회는_가입_이메일의_계정_한_줄을_돌려주고_없는_이메일은_두_조회_모두_0줄이다() throws IOException {
        List<String> statements = inquiryStatements();

        List<Map<String, String>> found = query(statements.get(0), "artist@example.com");
        assertThat(found).hasSize(1);
        assertThat(found.get(0).get("artist_id")).isEqualTo(artist.getId().toString());
        assertThat(found.get(0).get("status")).isEqualTo("ACTIVE");

        assertThat(query(statements.get(0), "nobody@example.com")).isEmpty();
        assertThat(query(statements.get(1), UUID.randomUUID().toString())).isEmpty();
    }

    @Test
    void 다른_아티스트의_기록은_나오지_않는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "inquiry-other@example.com");
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");
        insertRecord(other, "YOUTUBE", VIDEO_B, "1 day");

        assertThat(videoIds(inquiry(artist))).containsExactly(VIDEO_A);
    }

    @Test
    void 지운_지_35일이_넘은_기록은_나오지_않고_34일_된_기록은_나온다() throws IOException {
        insertRecord(artist, "YOUTUBE", VIDEO_A, "34 days");
        insertRecord(artist, "YOUTUBE", VIDEO_B, "36 days");

        assertThat(videoIds(inquiry(artist))).containsExactly(VIDEO_A);
    }

    @Test
    void 플랫폼이_빈_0행_기록은_나오지_않는다() throws IOException {
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");
        insertRecord(artist, null, null, "1 day");

        assertThat(inquiry(artist)).hasSize(1);
    }

    @Test
    void 같은_영상을_여러_번_지웠으면_한_줄이다() throws IOException {
        insertRecord(artist, "YOUTUBE", VIDEO_A, "5 days");
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");

        assertThat(videoIds(inquiry(artist))).containsExactly(VIDEO_A);
    }

    @Test
    void 대상이_빈_신고_처리_기록에_있는_영상은_taken_down이_참이다() throws IOException {
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");
        insertTakedown(VIDEO_A, null);

        assertThat(inquiry(artist))
                .singleElement()
                .satisfies(row -> assertThat(row.get("taken_down")).isEqualTo("t"));
    }

    @Test
    void 이_아티스트를_대상으로_한_신고_처리_기록에_있는_영상은_taken_down이_참이다() throws IOException {
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");
        insertTakedown(VIDEO_A, artist);

        assertThat(inquiry(artist))
                .singleElement()
                .satisfies(row -> assertThat(row.get("taken_down")).isEqualTo("t"));
    }

    @Test
    void 신고_처리_기록이_없거나_다른_아티스트를_대상으로_했으면_taken_down이_거짓이다() throws IOException {
        User other = newUser(UserRole.ARTIST, "inquiry-target@example.com");
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");
        insertRecord(artist, "YOUTUBE", VIDEO_B, "1 day");
        insertTakedown(VIDEO_B, other);

        assertThat(inquiry(artist))
                .extracting(row -> row.get("video_id") + "/" + row.get("taken_down"))
                .containsExactlyInAnyOrder(VIDEO_A + "/f", VIDEO_B + "/f");
    }

    @Test
    void 지금_목록에_있는_영상만_listed_now가_참이다() throws IOException {
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");
        insertRecord(artist, "YOUTUBE", VIDEO_B, "1 day");
        insertRow(artist, "YOUTUBE", VIDEO_A, null, "다시 넣은 영상");

        assertThat(inquiry(artist))
                .extracting(row -> row.get("video_id") + "/" + row.get("listed_now"))
                .containsExactlyInAnyOrder(VIDEO_A + "/t", VIDEO_B + "/f");
    }

    /** 특성 시험: 접수 기록과 대조해야 하는 이유(runbook "taken_down이 거짓이어도 회신 전에 접수 기록에서 …"). */
    @Test
    void 신고_뒤_같은_링크_id로_앱_삭제를_다시_보내면_신고_처리_기록이_먼저_지워져_taken_down이_거짓이다() throws Exception {
        UUID link = insertRow(artist, "YOUTUBE", VIDEO_A, null, "신고된 영상");
        jdbcTemplate.execute(PerformanceVideoLinkTakedownRunbookTest.takedownSql("YOUTUBE", VIDEO_A, ""));
        jdbcTemplate.update(
                "UPDATE performance_video_link_deletions SET deleted_at = now() - interval '31 days' WHERE id = ?",
                link);
        assertThat(inquiry(artist))
                .singleElement()
                .satisfies(row -> assertThat(row.get("taken_down")).as("신고 직후").isEqualTo("t"));

        deleteLink(artist, link.toString()).andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at > now() - interval '1 hour' FROM performance_video_link_deletions"
                                + " WHERE id = ? AND artist_id = ?",
                        Boolean.class,
                        link,
                        artist.getId()))
                .as("앱 삭제가 지운 링크 기록의 지운 시각을 이번 시각으로 바꿨다")
                .isTrue();
        expireTakedown(VIDEO_A);
        jdbcTemplate.execute(PerformanceVideoLinkTakedownRunbookTest.takedownSql("YOUTUBE", VIDEO_B, ""));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_takedowns WHERE video_id = ?",
                        Long.class,
                        VIDEO_A))
                .as("다음 신고 처리 SQL의 35일 정리가 지운 신고 처리 기록")
                .isZero();

        assertThat(inquiry(artist)).singleElement().satisfies(row -> {
            assertThat(row.get("video_id")).isEqualTo(VIDEO_A);
            assertThat(row.get("taken_down")).as("신고 처리 기록이 없어 거짓").isEqualTo("f");
            assertThat(row.get("listed_now")).isEqualTo("f");
        });
    }

    /** 문의 접수 뒤 탈퇴하고 같은 이메일로 재가입하면 이메일로 찾은 기록은 새 계정의 것이다(재가입하면 artist_id가 바뀐다). */
    @Test
    void 탈퇴_뒤_같은_이메일로_재가입한_새_계정의_기록은_옛_artist_id로_찾아도_나오지_않는다() throws IOException {
        insertRecord(artist, "YOUTUBE", VIDEO_A, "1 day");
        jdbcTemplate.queryForObject("SELECT withdraw_account(?)", String.class, artist.getId());
        User reborn = newUser(UserRole.ARTIST, "artist@example.com");
        insertRecord(reborn, "YOUTUBE", VIDEO_B, "1 day");

        assertThat(query(inquiryStatements().get(0), "artist@example.com"))
                .as("이메일로 찾으면 새 계정이다")
                .singleElement()
                .satisfies(row -> assertThat(row.get("artist_id"))
                        .isEqualTo(reborn.getId().toString()));
        assertThat(inquiry(artist)).as("옛 계정의 artist_id").isEmpty();
        assertThat(videoIds(inquiry(reborn))).containsExactly(VIDEO_B);
    }

    /** 특성 시험: 신고 뒤 같은 영상을 다시 넣으면 둘 다 참이고, 회신 표는 `listed_now`를 먼저 본다. */
    @Test
    void 신고_처리_뒤_같은_영상을_다시_넣으면_taken_down과_listed_now가_함께_참이다() throws Exception {
        insertRow(artist, "YOUTUBE", VIDEO_A, null, "신고된 영상");
        jdbcTemplate.execute(PerformanceVideoLinkTakedownRunbookTest.takedownSql("YOUTUBE", VIDEO_A, ""));
        insertRow(artist, "YOUTUBE", VIDEO_A, null, "다시 넣은 영상");

        assertThat(inquiry(artist)).singleElement().satisfies(row -> {
            assertThat(row.get("taken_down")).isEqualTo("t");
            assertThat(row.get("listed_now")).isEqualTo("t");
        });
    }

    @Test
    void 회신_표는_listed_now_줄이_taken_down_줄보다_앞이고_처음_맞는_줄로_회신한다고_적는다() throws IOException {
        String section = section();
        int listed = section.indexOf("| 둘째 조회의 줄이 `listed_now` 참 |");
        int takenDown = section.indexOf("| 둘째 조회의 줄이 `listed_now` 거짓이고, `taken_down` 참이거나");
        assertThat(listed).as("listed_now 줄").isNotNegative();
        assertThat(takenDown).as("taken_down 줄").isNotNegative();
        assertThat(listed).as("listed_now 줄이 앞이다").isLessThan(takenDown);
        assertThat(section).contains("처음 맞는 줄로 회신한다");
    }

    @Test
    void 운영자는_링크_표에_직접_넣지_않고_아티스트가_앱으로_다시_넣는다고_적는다() throws IOException {
        assertThat(section()).contains("운영자는 링크 표에 직접 넣지 않는다").contains("아티스트가 마이페이지 \"공연 영상\"에서 같은 주소로 다시 넣는 것이다");
    }

    @Test
    void 결과는_본인_확인한_연락처로만_보낸다고_적는다() throws IOException {
        assertThat(section()).contains("본인 확인한 연락처로만 보낸다");
    }

    @Test
    void 신고로_지운_영상은_이_절차로_되살리지_않는다고_적는다() throws IOException {
        assertThat(section()).contains("이 절차로 되살리지 않는다");
    }

    @Test
    void 둘째_조회는_이메일이_아니라_본인_확인을_마친_계정의_artist_id로_찾는다고_적는다() throws IOException {
        assertThat(section()).contains("둘째 조회는 이메일이 아니라 본인 확인을 마친 계정의 `artist_id`로 찾는다");
    }

    @Test
    void 다른_아티스트만_사칭_신고를_받았으면_접수_기록의_일치가_아니라고_적는다() throws IOException {
        assertThat(section()).contains("다른 아티스트만 사칭 신고를 받았으면 일치가 아니다");
    }

    @Test
    void taken_down이_거짓이어도_회신_전에_접수_기록에서_그_영상_ID를_찾는다고_적는다() throws IOException {
        assertThat(section()).contains("회신 전에 접수 기록에서 그 영상 ID를 찾는다");
    }

    // ---- 도우미 ----

    /** 지운 링크 기록 하나를 넣는다. 정리 트리거가 커밋 때 만료 기록을 바로 지우지 않게 트리거를 끈 트랜잭션에서 넣는다. */
    private void insertRecord(User owner, String platform, String videoId, String age) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_deletions (id, artist_id, platform, video_id, link_seq, deleted_at)"
                            + " VALUES (gen_random_uuid(), ?, CAST(? AS text), CAST(? AS text), CAST(? AS bigint),"
                            + " now() - CAST(? AS interval))",
                    owner.getId(),
                    platform,
                    videoId,
                    platform == null ? null : 1L,
                    age);
        });
    }

    /** 신고 처리 기록 하나를 넣는다. 대상이 null이면 그 영상의 모든 아티스트다. */
    private void insertTakedown(String videoId, User target) {
        if (target == null) {
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                            + " VALUES ('YOUTUBE', ?, NULL, now())",
                    videoId);
        } else {
            jdbcTemplate.update(
                    "INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                            + " VALUES ('YOUTUBE', ?, ?, now())",
                    videoId,
                    target.getId());
        }
    }

    /** 신고 처리 기록의 시각을 36일 전으로 돌린다. 기록 표는 UPDATE를 거절하므로 트리거를 끈 트랜잭션에서 한다. */
    private void expireTakedown(String videoId) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica");
            jdbcTemplate.update(
                    "UPDATE performance_video_link_takedowns SET recorded_at = now() - interval '36 days'"
                            + " WHERE video_id = ?",
                    videoId);
        });
    }

    /** 둘째 조회(영상별 줄)의 결과. 본인 확인을 마친 계정의 artist_id로 찾는다. */
    private List<Map<String, String>> inquiry(User owner) throws IOException {
        return query(inquiryStatements().get(1), owner.getId().toString());
    }

    private static List<String> videoIds(List<Map<String, String>> rows) {
        return rows.stream().map(row -> row.get("video_id")).toList();
    }

    private List<Map<String, String>> query(String sql, String parameter) {
        return jdbcTemplate.execute((ConnectionCallback<List<Map<String, String>>>) connection -> {
            List<Map<String, String>> rows = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int index = 1; index <= statement.getParameterMetaData().getParameterCount(); index++) {
                    statement.setString(index, parameter);
                }
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        Map<String, String> row = new LinkedHashMap<>();
                        for (int column = 1; column <= result.getMetaData().getColumnCount(); column++) {
                            row.put(result.getMetaData().getColumnLabel(column), result.getString(column));
                        }
                        rows.add(row);
                    }
                }
            }
            return rows;
        });
    }

    /**
     * 절의 sql 블록 둘을 문장 하나씩으로 읽는다. 첫 블록(이메일, `$1::text`)과 둘째 블록(artist_id, `$1::uuid`)의 `$1`을 `?`로 바꾸고
     * `\prompt`·`\bind` 줄은 뺀다.
     */
    private static List<String> inquiryStatements() throws IOException {
        Matcher blocks = Pattern.compile("(?s)```sql\\n(.*?)```").matcher(section());
        List<String> statements = new ArrayList<>();
        while (blocks.find()) {
            StringBuilder statement = new StringBuilder();
            for (String line : blocks.group(1).split("\\n")) {
                if (!line.startsWith("\\prompt ") && !line.startsWith("\\bind ")) {
                    statement.append(line).append('\n');
                }
            }
            statements.add(statement.toString());
        }
        assertThat(statements).as("문의 처리 절의 sql 블록(첫 조회, 둘째 조회)").hasSize(2);
        assertThat(statements.get(0)).contains("$1::text");
        assertThat(statements.get(1)).contains("$1::uuid");
        return statements.stream()
                .map(sql -> sql.replaceAll("\\$1::(text|uuid)", "?::$1"))
                .toList();
    }

    private static String section() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        int start = runbook.indexOf(HEADING);
        assertThat(start).as("runbook의 '" + HEADING + "' 절").isNotNegative();
        int end = runbook.indexOf("\n#", start + HEADING.length());
        return end < 0 ? runbook.substring(start) : runbook.substring(start, end);
    }
}
