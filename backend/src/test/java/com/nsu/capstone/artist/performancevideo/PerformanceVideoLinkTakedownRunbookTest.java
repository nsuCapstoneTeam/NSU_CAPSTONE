package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ConnectionCallback;

/**
 * 17 §9 "runbook": runbook의 "공연 영상 링크 찾기"·"공연 영상 링크 신고 처리 SQL"·"공연 영상 링크 신고 처리 뒤 확인" 절 SQL을 실제 PostgreSQL에서 돌린다
 * ({@code ExternalAccountTakedownRunbookTest}와 같은 방식). 신고는 24시간 안에 처리해야 하므로 사고 날 처음 돌려 보다 틀린 것을 알게
 * 되지 않게 한다.
 *
 * <p>Gradle은 runbook(.md)을 테스트 입력으로 알지 못한다. runbook만 고쳤을 때는
 * {@code ./gradlew cleanTest test --tests '*PerformanceVideoLinkTakedownRunbookTest'}로 강제로 돌린다.
 */
class PerformanceVideoLinkTakedownRunbookTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/external_account_takedown.md");
    private static final Pattern LOOKUP_BLOCK = Pattern.compile("(?s)### 공연 영상 링크 찾기.*?```sql\\n(.*?)```");
    private static final Pattern TAKEDOWN_BLOCK = Pattern.compile("(?s)### 공연 영상 링크 신고 처리 SQL.*?```sql\\n(.*?)```");
    private static final Pattern VERIFY_BLOCK = Pattern.compile("(?s)### 공연 영상 링크 신고 처리 뒤 확인.*?```sql\\n(.*?)```");

    @Test
    void 대상을_비우면_그_영상의_기록_이전_행이_모두_지워지고_다른_영상은_남으며_결과_줄과_지운_링크_기록이_남는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-other@example.com");
        UUID reported = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        UUID kept = insertRow(artist, "VIMEO", "76979871", null, "다른 영상");
        UUID otherSame = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");

        List<Map<String, String>> found = jdbcTemplate.queryForList(lookupSql("YOUTUBE", YOUTUBE_ID)).stream()
                .map(row -> Map.of("id", row.get("id").toString()))
                .toList();
        assertThat(found)
                .extracting(row -> row.get("id"))
                .containsExactlyInAnyOrder(reported.toString(), otherSame.toString());

        List<Map<String, String>> rows = runQuery(takedownSql("YOUTUBE", YOUTUBE_ID, ""));

        assertThat(ids()).containsExactly(kept);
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
    void 대상_아티스트를_주면_그_아티스트의_행만_지워지고_같은_영상의_다른_아티스트_행은_남는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-target@example.com");
        UUID reported = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "사칭 영상");
        UUID otherSame = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");

        List<Map<String, String>> rows =
                runQuery(takedownSql("YOUTUBE", YOUTUBE_ID, artist.getId().toString()));

        assertThat(ids()).containsExactly(otherSame);
        assertThat(rows).extracting(row -> row.get("link_id")).containsExactly(reported.toString());
    }

    @Test
    void 맞는_행이_0개여도_신고_처리_기록이_남고_결과는_link_id가_빈_한_줄이다() throws IOException {
        List<Map<String, String>> rows = runQuery(takedownSql("YOUTUBE", YOUTUBE_ID, ""));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("link_id")).isNull();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_takedowns WHERE id = ?::uuid",
                        Long.class,
                        rows.get(0).get("takedown_id")))
                .isOne();
    }

    @Test
    void 기록_시각_뒤에_추가된_같은_영상_행은_신고_처리_SQL과_확인_SQL_둘_다에서_남는다() throws IOException {
        UUID later = insertLinkCreatedAt(artist, YOUTUBE_ID, "now() + interval '1 hour'");

        List<Map<String, String>> rows = runQuery(takedownSql("YOUTUBE", YOUTUBE_ID, ""));
        assertThat(ids()).containsExactly(later);
        assertThat(rows).extracting(row -> row.get("link_id")).containsOnlyNulls();

        List<Map<String, String>> verified = runQuery(verifySql(rows.get(0).get("takedown_id")));
        assertThat(ids()).containsExactly(later);
        assertThat(verified).extracting(row -> row.get("link_id")).containsOnlyNulls();
    }

    @Test
    void 확인_SQL은_신고_처리_뒤_들어온_기록_이전_행을_지우고_줄을_돌려주며_다시_돌리면_빈_한_줄이고_없는_ID면_줄이_없다() throws IOException {
        String takedownId =
                runQuery(takedownSql("YOUTUBE", YOUTUBE_ID, "")).get(0).get("takedown_id");
        UUID missed = insertLinkCreatedAt(
                artist,
                YOUTUBE_ID,
                "(SELECT recorded_at FROM performance_video_link_takedowns WHERE id = '" + takedownId
                        + "') - interval '1 minute'");

        List<Map<String, String>> first = runQuery(verifySql(takedownId));
        assertThat(first).hasSize(1);
        assertThat(first.get(0).get("link_id")).isEqualTo(missed.toString());
        assertThat(first.get(0).get("artist_id")).isEqualTo(artist.getId().toString());
        assertThat(ids()).isEmpty();

        List<Map<String, String>> again = runQuery(verifySql(takedownId));
        assertThat(again).hasSize(1);
        assertThat(again.get(0).get("link_id")).isNull();

        assertThat(runQuery(verifySql(UUID.randomUUID()))).isEmpty();
    }

    @Test
    void 신고_처리_SQL은_35일_넘은_기록을_지우고_35일_안의_기록은_남긴다() throws IOException {
        UUID old = insertTakedown("now() - interval '36 days'");
        UUID recent = insertTakedown("now() - interval '34 days'");

        runQuery(takedownSql("YOUTUBE", YOUTUBE_ID, ""));

        assertThat(jdbcTemplate.queryForList("SELECT id FROM performance_video_link_takedowns", UUID.class))
                .contains(recent)
                .doesNotContain(old)
                .hasSize(2);
    }

    @Test
    void 신고_처리_SQL에_없는_아티스트_ID를_넣으면_실패하고_기록도_링크_삭제도_없다() throws IOException {
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");
        String sql = takedownSql("YOUTUBE", YOUTUBE_ID, UUID.randomUUID().toString());

        assertThat(sqlState(() -> runQuery(sql))).isEqualTo("23503");

        assertThat(ids()).containsExactly(link);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .isZero();
    }

    @Test
    void Vimeo_영상도_플랫폼과_영상_ID로_찾는다() throws IOException {
        UUID vimeo = insertRow(artist, "VIMEO", "76979871", "abcdef1234", "Vimeo 영상");
        insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "YouTube 영상");

        assertThat(jdbcTemplate.queryForList(lookupSql("VIMEO", "76979871")))
                .extracting(row -> row.get("id"))
                .containsExactly(vimeo);
    }

    @Test
    void 공연_영상_링크_절의_슬래시_명령_줄에는_줄_끝_주석이_없고_새_두_블록도_이_절_안이다() throws IOException {
        String section = section();
        assertThat(section)
                .as("신고 처리 SQL 블록과 확인 블록도 이 절 안이다")
                .contains("\\set target_artist_id")
                .contains("\\set takedown_id");
        List<String> offending = section.lines()
                .filter(line -> line.startsWith("\\set") && line.contains("--"))
                .toList();

        assertThat(section.lines().filter(line -> line.startsWith("\\set"))).hasSizeGreaterThanOrEqualTo(7);
        assertThat(offending).isEmpty();
    }

    @Test
    void 신고_처리_SQL_블록은_링크_표를_먼저_잠그고_그_뒤에_신고_처리_기록을_쓴다() throws IOException {
        String sql = block(TAKEDOWN_BLOCK, "공연 영상 링크 신고 처리 SQL");

        int lock = sql.indexOf("LOCK TABLE performance_video_links");
        assertThat(lock).as("LOCK TABLE performance_video_links").isNotNegative();
        assertThat(lock).isLessThan(sql.indexOf("DELETE FROM performance_video_link_takedowns"));
        assertThat(lock).isLessThan(sql.indexOf("INSERT INTO performance_video_link_takedowns"));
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
        assertThat(runbook).doesNotContain("### 공연 영상 링크 삭제 SQL").doesNotContain("### 공연 영상 링크 신고 처리 기록");
    }

    @Test
    void 사칭은_대상_아티스트_줄만_지운다고_적는다() throws IOException {
        assertThat(section())
                .contains("그 주소의 아티스트 ID를 `target_artist_id`에 넣는다")
                .contains("그 아티스트의 줄만 지워지고 다른 줄은 남는다")
                .contains("24시간 안에 대상을 특정하지 못하면 `target_artist_id`를 빈 값으로 두고");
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

    private static String lookupSql(String platform, String videoId) throws IOException {
        return block(LOOKUP_BLOCK, "공연 영상 링크 찾기")
                .replace(":'platform'", "'" + platform + "'")
                .replace(":'video_id'", "'" + videoId + "'");
    }

    /** runbook "공연 영상 링크 신고 처리 SQL" 절의 SQL에 세 값을 넣은 것. 대상 아티스트가 없으면 빈 문자열이다. */
    static String takedownSql(String platform, String videoId, String targetArtistId) throws IOException {
        return block(TAKEDOWN_BLOCK, "공연 영상 링크 신고 처리 SQL")
                .replace(":'platform'", "'" + platform + "'")
                .replace(":'video_id'", "'" + videoId + "'")
                .replace(":'target_artist_id'", "'" + targetArtistId + "'");
    }

    /** runbook "공연 영상 링크 신고 처리 뒤 확인" 절의 SQL에 신고 처리 기록 ID를 넣은 것. */
    static String verifySql(Object takedownId) throws IOException {
        return block(VERIFY_BLOCK, "공연 영상 링크 신고 처리 뒤 확인").replace(":'takedown_id'", "'" + takedownId + "'");
    }

    /** runbook SQL을 psql처럼 돌리고 그 안의 SELECT 결과 줄을 열 이름과 값(문자열)으로 돌려준다. */
    List<Map<String, String>> runQuery(String sql) {
        return jdbcTemplate.execute((ConnectionCallback<List<Map<String, String>>>) connection -> {
            List<Map<String, String>> rows = new ArrayList<>();
            try (Statement statement = connection.createStatement()) {
                boolean hasResultSet = statement.execute(sql);
                while (hasResultSet || statement.getUpdateCount() != -1) {
                    if (hasResultSet) {
                        try (ResultSet result = statement.getResultSet()) {
                            while (result.next()) {
                                Map<String, String> row = new LinkedHashMap<>();
                                for (int column = 1;
                                        column <= result.getMetaData().getColumnCount();
                                        column++) {
                                    row.put(result.getMetaData().getColumnLabel(column), result.getString(column));
                                }
                                rows.add(row);
                            }
                        }
                    }
                    hasResultSet = statement.getMoreResults();
                }
            } catch (SQLException e) {
                try (Statement rollback = connection.createStatement()) {
                    rollback.execute("ROLLBACK");
                }
                throw e;
            }
            return rows;
        });
    }

    private UUID insertLinkCreatedAt(User owner, String videoId, String createdAtSql) {
        return jdbcTemplate.queryForObject(
                "INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)"
                        + " VALUES (gen_random_uuid(), ?, 'YOUTUBE', ?, '영상', " + createdAtSql + ") RETURNING id",
                UUID.class,
                owner.getId(),
                videoId);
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
