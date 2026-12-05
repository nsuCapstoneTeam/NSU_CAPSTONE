package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * runbook(docs/runbook/ai_consent_withdrawal.md)의 운영자 철회(ADR ai_recommendation_optin/00 결정 11)를 문서가 말하는 대로
 * psql로 실행한다. runbook은 build.gradle의 test 입력이다.
 */
class AiConsentWithdrawalRunbookTest extends AiRecommendationIntegrationTestBase {

    private static final Path RUNBOOK = Path.of("../docs/runbook/ai_consent_withdrawal.md");

    @Autowired
    PostgreSQLContainer postgres;

    @Autowired
    DataSource dataSource;

    /** 운영자의 철회와 앱의 끄기가 다른 문장이 되지 않게 한다. */
    @Test
    void theRunbookRunsTheSameStatementsAsTurningOff() throws IOException {
        assertThat(withdrawalSql().strip()).isEqualTo(AiConsentTable.WITHDRAWAL_SCRIPT);
    }

    @Test
    void anOperatorCanWithdrawTheConsentOfASuspendedArtist() throws Exception {
        insertOpenConsent(artist, "v0", NOW.minusSeconds(60));
        changeStatus(artist, "SUSPENDED");

        runWithPsql(variables().replace("<아티스트 UUID>", artist.getId().toString()) + withdrawalSql());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT end_reason FROM ai_analysis_consents WHERE artist_id = ?",
                        String.class,
                        artist.getId()))
                .isEqualTo("WITHDRAWN");
        changeStatus(artist, "ACTIVE");
        getSetting(artist).andExpect(content().json("""
                {"isTurnedOn": false, "revision": 1,
                 "notRecommendableReasons": ["NOT_TURNED_ON", "NO_RECOMMENDABLE_MUSIC"]}
                """));
        // 철회 전에 화면이 받은 revision(0)으로 보낸 버전 갱신
        turnOn(artist, "v1", 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_RECOMMENDATION_STATE_CHANGED"));
        assertThat(consentRows(artist)).isEqualTo(1);
    }

    /** 사전 확인과 철회는 따로 실행되므로, 운영자는 철회가 돌려준 revision으로 반영 여부를 판단한다. */
    @Test
    void aWithdrawalPrintsTheRevisionItWrote() throws Exception {
        insertOpenConsent(artist, "v0", NOW.minusSeconds(60));

        String output =
                runWithPsql(variables().replace("<아티스트 UUID>", artist.getId().toString()) + withdrawalSql());

        assertThat(output).containsPattern("revision\\s*\\R-+\\R\\s*1\\R\\(1 row\\)\\s+INSERT 0 1\\s+COMMIT");
    }

    /** 사전 확인 뒤에 계정이 탈퇴하면 스크립트는 COMMIT되지만 0행이라, 운영자가 미처리로 가려낸다. */
    @Test
    void aWithdrawalOfAnAccountThatLeftAfterThePrecheckPrintsNoRowAndWritesNothing() throws Exception {
        insertOpenConsent(artist, "v0", NOW.minusSeconds(60));
        changeStatus(artist, "WITHDRAWN");

        String output =
                runWithPsql(variables().replace("<아티스트 UUID>", artist.getId().toString()) + withdrawalSql());

        assertThat(output).containsPattern("revision\\s*\\R-+\\R\\(0 rows\\)\\s+INSERT 0 0\\s+COMMIT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ai_analysis_consents WHERE artist_id = ? AND ended_at IS NULL",
                        Long.class,
                        artist.getId()))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ai_recommendation_revisions WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .isZero();
    }

    /**
     * 운영자 접속의 기본 격리 수준이 `REPEATABLE READ`여도 철회는 성공해야 한다. 잠금을 기다리기 전의 스냅숏을 쓰면 먼저 잠금을 잡은
     * 앱 쓰기가 올린 revision과 부딪혀 `40001`로 롤백된다.
     */
    @Test
    void aWithdrawalSucceedsAfterWaitingOnAnAppWriteEvenOnARepeatableReadConnection() throws Exception {
        insertOpenConsent(artist, "v0", NOW.minusSeconds(60));
        String script = "SET default_transaction_isolation = 'repeatable read';\n"
                + variables().replace("<아티스트 UUID>", artist.getId().toString())
                + withdrawalSql();

        try (ExecutorService operator = Executors.newSingleThreadExecutor();
                Connection appWrite = dataSource.getConnection()) {
            appWrite.setAutoCommit(false);
            try (Statement statement = appWrite.createStatement()) {
                statement.execute("SELECT pg_advisory_xact_lock(hashtextextended('ai_analysis_consent:' || '"
                        + artist.getId() + "'::uuid, 0))");
                statement.execute("INSERT INTO ai_recommendation_revisions (artist_id, revision) VALUES ('"
                        + artist.getId() + "', 1)");
            }
            Future<?> withdrawal = operator.submit(() -> {
                runWithPsql(script);
                return null;
            });
            awaitAdvisoryLockWait();

            appWrite.commit();

            withdrawal.get(10, TimeUnit.SECONDS);
        }

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT revision FROM ai_recommendation_revisions WHERE artist_id = ?",
                        Long.class,
                        artist.getId()))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT end_reason FROM ai_analysis_consents WHERE artist_id = ?",
                        String.class,
                        artist.getId()))
                .isEqualTo("WITHDRAWN");
    }

    private void awaitAdvisoryLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%pg_advisory_xact_lock%");
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("advisory 잠금을 기다리는 철회가 없다");
    }

    private static String withdrawalSql() throws IOException {
        return block("sql\n(BEGIN;\n.*?)");
    }

    private static String variables() throws IOException {
        return block("text\n(\\\\set .*?)");
    }

    private static String block(String body) throws IOException {
        Matcher matcher = Pattern.compile("(?s)```" + body + "```").matcher(Files.readString(RUNBOOK));
        assertThat(matcher.find()).as("runbook의 블록: %s", body).isTrue();
        return matcher.group(1);
    }

    private String runWithPsql(String script) throws IOException, InterruptedException {
        String path = "/tmp/ai-consent-withdrawal.sql";
        postgres.copyFileToContainer(Transferable.of(script.getBytes(StandardCharsets.UTF_8)), path);
        ExecResult result = postgres.execInContainer(
                "psql", "-X", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(), "-f", path);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        return result.getStdout();
    }
}
