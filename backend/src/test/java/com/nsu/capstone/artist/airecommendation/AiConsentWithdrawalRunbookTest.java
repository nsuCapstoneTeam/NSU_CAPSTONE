package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    private void runWithPsql(String script) throws IOException, InterruptedException {
        String path = "/tmp/ai-consent-withdrawal.sql";
        postgres.copyFileToContainer(Transferable.of(script.getBytes(StandardCharsets.UTF_8)), path);
        ExecResult result = postgres.execInContainer(
                "psql", "-X", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(), "-f", path);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }
}
