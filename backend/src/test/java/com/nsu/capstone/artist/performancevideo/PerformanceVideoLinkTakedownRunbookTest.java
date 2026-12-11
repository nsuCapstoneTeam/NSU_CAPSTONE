package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ConnectionCallback;

/**
 * 17 §9 "runbook": runbook의 "공연 영상 링크 찾기"·"공연 영상 링크 삭제 SQL" 절 SQL을 실제 PostgreSQL에서 돌린다
 * ({@code ExternalAccountTakedownRunbookTest}와 같은 방식). 신고는 24시간 안에 처리해야 하므로 사고 날 처음 돌려 보다 틀린 것을 알게
 * 되지 않게 한다.
 *
 * <p>Gradle은 runbook(.md)을 테스트 입력으로 알지 못한다. runbook만 고쳤을 때는
 * {@code ./gradlew cleanTest test --tests '*PerformanceVideoLinkTakedownRunbookTest'}로 강제로 돌린다.
 */
class PerformanceVideoLinkTakedownRunbookTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/external_account_takedown.md");
    private static final Pattern LOOKUP_BLOCK = Pattern.compile("(?s)### 공연 영상 링크 찾기.*?```sql\\n(.*?)```");
    private static final Pattern DELETE_BLOCK = Pattern.compile("(?s)### 공연 영상 링크 삭제 SQL.*?```sql\\n(.*?)```");

    @Test
    void 영상_ID로_찾은_행을_지우면_그_행만_사라지고_다른_아티스트의_같은_영상은_남는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-other@example.com");
        UUID reported = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");
        UUID kept = insertRow(artist, "VIMEO", "76979871", null, "다른 영상");
        UUID otherSame = insertRow(other, "YOUTUBE", YOUTUBE_ID, null, "함께 한 공연");

        List<Map<String, Object>> found = jdbcTemplate.queryForList(lookupSql("YOUTUBE", YOUTUBE_ID));
        assertThat(found).extracting(row -> row.get("id")).containsExactlyInAnyOrder(reported, otherSame);

        runDeleteSql(reported, artist.getId());

        assertThat(ids()).containsExactlyInAnyOrder(kept, otherSame);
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
    void 삭제_SQL로_지운_링크는_지운_링크_기록에_남는다() throws IOException {
        UUID reported = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "신고된 영상");

        runDeleteSql(reported, artist.getId());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_deletions WHERE id = ?", Long.class, reported))
                .isOne();
    }

    /** 지울 행은 링크 ID와 아티스트 ID가 함께 정한다. 다른 줄의 아티스트 ID를 잘못 붙이면 아무것도 지우지 않는다. */
    @Test
    void 링크_ID와_아티스트_ID가_다른_줄이면_아무것도_지우지_않는다() throws IOException {
        User other = newUser(UserRole.ARTIST, "runbook-mismatch@example.com");
        UUID link = insertRow(artist, "YOUTUBE", YOUTUBE_ID, null, "영상");

        runDeleteSql(link, other.getId());

        assertThat(ids()).containsExactly(link);
    }

    @Test
    void 공연_영상_링크_절의_슬래시_명령_줄에는_줄_끝_주석이_없다() throws IOException {
        String section = section();
        List<String> offending = section.lines()
                .filter(line -> line.startsWith("\\set") && line.contains("--"))
                .toList();

        assertThat(section.lines().filter(line -> line.startsWith("\\set"))).isNotEmpty();
        assertThat(offending).isEmpty();
    }

    @Test
    void YouTube_권리_침해는_두_조회가_모두_0줄일_때_끝내고_사칭은_대상_아티스트_줄만_지운다고_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String section = section();

        assertThat(runbook).as("외부 계정의 영상 링크 조회 절").contains("### 영상 링크");
        assertThat(section)
                .contains("YouTube 영상 권리 침해 신고는 위 \"영상 링크\" 조회도 0줄이어야 끝낸다")
                .contains("둘 다 0줄이면 신고자에게 회신하고 끝낸다")
                .contains("그 주소의 아티스트 ID와 같은 `artist_id` 줄만 지운다")
                .contains("24시간 안에 대상을 특정하지 못하면 그 영상 ID의 줄을 모두 지우고");
    }

    @Test
    void 처리_순서_2단계는_YouTube_영상은_두_조회를_모두_하고_Vimeo_영상은_공연_영상_링크_절로_바로_간다고_적는다() throws IOException {
        String step2 = between(Files.readString(RUNBOOK), "2. 신고된 링크의 종류로", "\n3. ");

        assertThat(step2)
                .contains("YouTube 영상 링크: \"대상 찾기\"의 \"영상 링크\" 조회와 아래 \"공연 영상 링크 찾기\" 조회를 모두 한다")
                .contains("둘 다 0줄일 때만 회신하고 끝낸다")
                .contains("Vimeo 영상 링크: 외부 계정 연결에는 Vimeo가 없다. 바로 아래 \"공연 영상 링크\" 절로 간다");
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
    void 표_복원을_마치면_사고_시각에_처리_중이던_신고와_사고_뒤_처리한_신고를_처리_상태로_골라_다시_조회한다고_적는다() throws IOException {
        assertThat(section())
                .contains("표만 백업에서 되돌리는 복원(ADR external_links/01 설계 상세)을 마친 운영자는")
                .contains("사고 시각에 아직 처리 중이던 공연 영상 신고와 사고 시각 뒤에 처리(0줄로 종결 포함)한 공연 영상 신고를" + " 이 조회로 모두 다시 본다")
                .contains("접수 시각이 아니라 처리 상태로 고른다");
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

    /** runbook "공연 영상 링크 삭제 SQL" 절의 SQL에 두 값을 넣은 것. */
    static String deleteSql(UUID linkId, UUID artistId) throws IOException {
        return block(DELETE_BLOCK, "공연 영상 링크 삭제 SQL")
                .replace(":'link_id'", "'" + linkId + "'")
                .replace(":'artist_id'", "'" + artistId + "'");
    }

    private void runDeleteSql(UUID linkId, UUID artistId) throws IOException {
        String sql = deleteSql(linkId, artistId);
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
