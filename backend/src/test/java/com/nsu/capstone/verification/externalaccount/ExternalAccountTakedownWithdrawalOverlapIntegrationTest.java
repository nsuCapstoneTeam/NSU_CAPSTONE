package com.nsu.capstone.verification.externalaccount;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.withdrawal.WithdrawalOverlapTestBase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 운영자의 외부 계정 삭제 SQL(runbook)이 탈퇴와 겹쳐도 교착하지 않고 연결과 감사 기록이 남지 않는다(ADR authentication/02 D6). */
class ExternalAccountTakedownWithdrawalOverlapIntegrationTest extends WithdrawalOverlapTestBase {

    private static final Path RUNBOOK = Path.of("../docs/runbook/external_account_takedown.md");
    private static final Pattern SQL_BLOCK = Pattern.compile("(?s)## 삭제 SQL.*?```sql\\n(.*?)```");

    @Test
    void 탈퇴가_먼저_커밋하면_삭제_SQL은_지울_연결이_없어_감사_기록도_남기지_않는다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        externalAccount(artist);
        UUID accountId = accountOf(artist);

        writeDuringWithdrawal(artist, () -> takedown(accountId, artist));

        assertThat(count("external_accounts", "artist_id", artist)).isZero();
        assertThat(count("external_account_audit_events", "artist_id", artist)).isZero();
    }

    @Test
    void 삭제_SQL이_먼저면_탈퇴가_교착_없이_기다렸다가_감사_기록까지_지운다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        externalAccount(artist);
        UUID accountId = accountOf(artist);

        withdrawalDuringWrite(artist, "external_accounts", () -> takedown(accountId, artist));

        assertThat(count("external_accounts", "artist_id", artist)).isZero();
        assertThat(count("external_account_audit_events", "artist_id", artist)).isZero();
    }

    private UUID accountOf(User artist) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM external_accounts WHERE artist_id = ?", UUID.class, artist.getId());
    }

    private Object takedown(UUID accountId, User artist) throws SQLException {
        String sql = runbookSql()
                .replace(":'account_id'", "'" + accountId + "'")
                .replace(":'artist_id'", "'" + artist.getId() + "'")
                .replace(":'provider'", "'YOUTUBE'")
                .replace(":'reason'", "'TAKEDOWN_RIGHTS'");
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute(sql);
            } catch (SQLException e) {
                try (Statement rollback = connection.createStatement()) {
                    rollback.execute("ROLLBACK");
                }
                throw e;
            }
        }
        return null;
    }

    private static String runbookSql() {
        try {
            Matcher block = SQL_BLOCK.matcher(Files.readString(RUNBOOK));
            assertThat(block.find()).as("runbook '## 삭제 SQL'").isTrue();
            return block.group(1).replaceAll("(?m)^\\\\.*\n", "");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
