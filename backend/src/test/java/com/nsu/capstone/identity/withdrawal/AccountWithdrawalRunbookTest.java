package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** runbook(docs/runbook/account_withdrawal.md)의 SQL 블록을 그대로 읽어 psql 변수만 값으로 바꿔 돌린다. */
class AccountWithdrawalRunbookTest extends AccountWithdrawalIntegrationTestBase {

    private static final Path RUNBOOK = Path.of("../docs/runbook/account_withdrawal.md");
    private static final String MUSIC = "music(삭제 안 됨·본인확인 참조 남음)";
    private static final String EVENTS = "events(삭제 안 됨·내용 남음)";

    @Autowired
    private DataSource dataSource;

    @Test
    void 아티스트에게_탈퇴_블록을_실행하면_확인_조회가_모두_0이다() throws Exception {
        User artist = seededArtist("artist");
        assertThat(remaining(artist)).as("실행 전에는 남은 것이 있다").anyMatch(count -> count > 0);

        run(block("탈퇴"), artist);

        assertThat(remaining(artist)).hasSizeGreaterThan(20).containsOnly(0L);
    }

    @Test
    void 정지한_행사_담당자도_같은_블록으로_처리하고_다시_실행해도_같다() throws Exception {
        User owner = seededEventPartner("owner");
        changeStatus(owner, "SUSPENDED");

        run(block("탈퇴"), owner);
        run(block("탈퇴"), owner);

        assertThat(remaining(owner)).containsOnly(0L);
    }

    @Test
    void 확인_조회는_삭제_시각만_채운_행사와_본인확인_참조가_남은_곡을_남은_것으로_본다() throws Exception {
        User owner = seededEventPartner("owner");
        run(block("탈퇴"), owner);
        assertThat(remaining(owner)).containsOnly(0L);

        jdbcTemplate.update(
                "UPDATE events SET description = '담당자 010-0000-0000' WHERE event_partner_id = ?", owner.getId());
        assertThat(remaining(owner, EVENTS)).as("삭제됐지만 설명이 남은 행사").isPositive();

        User artist = seededArtist("artist");
        run(block("탈퇴"), artist);
        assertThat(remaining(artist)).containsOnly(0L);
        UUID verification = identityVerification(artist);
        jdbcTemplate.update(
                "UPDATE music SET registration_identity_verification_id = ? WHERE artist_id = ? AND deleted_at IS NOT NULL",
                verification,
                artist.getId());
        assertThat(remaining(artist, MUSIC)).as("삭제됐지만 본인확인 참조가 남은 곡").isPositive();
    }

    @Test
    void 확인_조회는_장소_주소만_남은_삭제한_행사를_남은_것으로_본다() throws Exception {
        User owner = seededEventPartner("owner");
        run(block("탈퇴"), owner);
        assertThat(remaining(owner)).containsOnly(0L);

        jdbcTemplate.update(
                "UPDATE events SET venue_address = '서울 강남구 테헤란로 152' WHERE event_partner_id = ?", owner.getId());

        assertThat(remaining(owner, EVENTS)).as("삭제됐지만 장소 주소가 남은 행사").isPositive();
    }

    private List<Long> remaining(User user) {
        return confirmRows(user).stream()
                .map(row -> ((Number) row.get("remaining")).longValue())
                .toList();
    }

    /** 확인 결과에서 그 항목 한 줄의 remaining. 다른 항목의 값이 섞이지 않는다. */
    private long remaining(User user, String item) {
        return confirmRows(user).stream()
                .filter(row -> item.equals(row.get("item")))
                .map(row -> ((Number) row.get("remaining")).longValue())
                .reduce((a, b) -> {
                    throw new AssertionError("항목이 둘 이상: " + item);
                })
                .orElseThrow(() -> new AssertionError("확인 결과에 항목이 없음: " + item));
    }

    private List<Map<String, Object>> confirmRows(User user) {
        return jdbcTemplate.queryForList(
                block("확인").replace(":'user_id'", "'" + user.getId() + "'").replace(";", ""));
    }

    private void run(String sql, User user) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql.replace(":'user_id'", "'" + user.getId() + "'"));
        }
    }

    /** 그 제목 절의 첫 SQL 블록에서 psql 슬래시 명령을 뺀 것 */
    private static String block(String heading) {
        try {
            Matcher matcher = Pattern.compile("(?s)\n## " + heading + "\n.*?```sql\n(.*?)```")
                    .matcher(Files.readString(RUNBOOK));
            assertThat(matcher.find()).as("runbook의 '%s' 절", heading).isTrue();
            return matcher.group(1).replaceAll("(?m)^\\\\.*\n", "");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
