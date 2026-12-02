package com.nsu.capstone.admin;

import static com.nsu.capstone.admin.AdminRunbook.quoted;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** runbook의 운영자·키 SQL을 실제 PostgreSQL에서 돌린다(ADR admin_system/00 5번 "테스트 기준"). */
class AdminRunbookTest extends AdminIntegrationTestBase {

    @Autowired
    private PostgreSQLContainer postgres;

    private AdminRunbook runbook;

    @BeforeEach
    void createRunbook() {
        runbook = new AdminRunbook(postgres);
    }

    private AdminRunbook.Output register(String login) {
        return runbook.run("운영자 등록 SQL", Map.of("login", quoted(login)));
    }

    private AdminRunbook.Output issue(String login, String digestHex, String days) {
        return runbook.run("키 발급 SQL", Map.of("login", quoted(login), "digest", quoted(digestHex), "days", days));
    }

    private void insertRecord(String route, UUID requestId, String occurredAt) {
        jdbcTemplate.update(
                "INSERT INTO admin_access_records"
                        + " (id, operator_login, api_key_id, request_id, route, subject_user_id, occurred_at)"
                        + " SELECT uuidv7(), operator_login, id, ?, ?, NULL, ?::timestamptz FROM admin_api_keys",
                requestId,
                route,
                occurredAt);
    }

    private AdminRunbook.Output revoke(UUID keyId) {
        return runbook.run("키 폐기 SQL", Map.of("key_id", quoted(keyId)));
    }

    private UUID onlyKeyId() {
        return jdbcTemplate.queryForObject("SELECT id FROM admin_api_keys", UUID.class);
    }

    private String revokedAt(UUID keyId) {
        return jdbcTemplate.queryForObject(
                "SELECT revoked_at::text FROM admin_api_keys WHERE id = ?", String.class, keyId);
    }

    private AdminRunbook.Output disable(String login) {
        return runbook.run("운영자 비활성화 SQL", Map.of("login", quoted(login)));
    }

    private Integer unrevokedKeys() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM admin_api_keys WHERE revoked_at IS NULL", Integer.class);
    }

    @Test
    void 키_발급_SQL은_해시만_저장하고_지정한_일수_뒤에_만료한다() {
        register("octocat");
        AdminTestKey key = AdminTestKey.generate();

        AdminRunbook.Output output = issue("octocat", key.digestHex(), "30");

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("INSERT 0 1");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT operator_login || ' ' || encode(key_digest, 'hex') || ' ' || (expires_at - created_at)::text"
                                + " FROM admin_api_keys",
                        String.class))
                .isEqualTo("octocat " + key.digestHex() + " 30 days");
    }

    @Test
    void 키_발급_SQL은_90일을_넘는_수명을_DB가_거절한다() {
        register("octocat");

        AdminRunbook.Output output = issue("octocat", AdminTestKey.generate().digestHex(), "91");

        assertThat(output.exitCode()).as(output.stdout()).isNotZero();
        assertThat(output.stderr()).contains("ck_admin_api_keys_lifetime");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM admin_api_keys", Integer.class))
                .isZero();
    }

    @Test
    void 키_발급_SQL은_32바이트가_아닌_해시를_DB가_거절한다() {
        register("octocat");

        AdminRunbook.Output output =
                issue("octocat", AdminTestKey.generate().digestHex().substring(2), "30");

        assertThat(output.exitCode()).as(output.stdout()).isNotZero();
        assertThat(output.stderr()).contains("ck_admin_api_keys_digest_length");
    }

    @Test
    void 키_발급_SQL은_이미_있는_해시를_DB가_거절한다() {
        register("octocat");
        AdminTestKey key = AdminTestKey.generate();
        issue("octocat", key.digestHex(), "30");

        AdminRunbook.Output output = issue("octocat", key.digestHex(), "30");

        assertThat(output.exitCode()).as(output.stdout()).isNotZero();
        assertThat(output.stderr()).contains("uk_admin_api_keys_digest");
    }

    @Test
    void 접속기록_점검_SQL은_기록이_없는_기간에_오류_없이_돈다() {
        AdminRunbook.Output output = runbook.run("접속기록 점검 (월 1회)", Map.of());

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stderr()).isEmpty();
    }

    @Test
    void 관리자_경로가_아닌_접속기록은_DB가_거절한다() {
        register("octocat");
        issue("octocat", AdminTestKey.generate().digestHex(), "30");

        assertThatThrownBy(() -> insertRecord("GET /api/v1/users/me", UUID.randomUUID(), "2026-12-01T10:00:00+09:00"))
                .hasMessageContaining("ck_admin_access_records_route");
    }

    @Test
    void 겹친_시간의_요청_SQL은_끝_시각의_그_초까지_돌려준다() {
        register("octocat");
        issue("octocat", AdminTestKey.generate().digestHex(), "30");
        UUID early = UUID.randomUUID();
        UUID late = UUID.randomUUID();
        UUID nextSecond = UUID.randomUUID();
        insertRecord("GET /api/admin/v1/artists/{artistId}", early, "2026-12-01T10:30:00.300+09:00");
        insertRecord("GET /api/admin/v1/artists/{artistId}", late, "2026-12-01T10:30:00.900+09:00");
        insertRecord("GET /api/admin/v1/artists/{artistId}", nextSecond, "2026-12-01T10:30:01+09:00");

        AdminRunbook.Output output = runbook.runSql(AdminRunbook.withValues(
                AdminRunbook.blockStartingWith("-- 겹친 시간의 요청(겹친 구간마다 실행)"),
                Map.of(
                        "login", quoted("octocat"),
                        "overlap_from", quoted("2026-12-01 10:00:00"),
                        "overlap_to", quoted("2026-12-01 10:30:00"))));

        assertThat(output.stderr()).isEmpty();
        assertThat(output.stdout())
                .contains("(2 rows)")
                .contains(early.toString(), late.toString())
                .doesNotContain(nextSecond.toString());
    }

    @Test
    void 키_폐기_SQL은_두_번_실행해도_처음_폐기_시각이_바뀌지_않는다() {
        register("octocat");
        issue("octocat", AdminTestKey.generate().digestHex(), "30");
        UUID keyId = onlyKeyId();

        AdminRunbook.Output first = revoke(keyId);
        String revokedAt = revokedAt(keyId);
        AdminRunbook.Output second = revoke(keyId);

        assertThat(first.stdout()).contains("UPDATE 1");
        assertThat(revokedAt).isNotNull();
        assertThat(second.stdout()).contains("UPDATE 0");
        assertThat(revokedAt(keyId)).isEqualTo(revokedAt);
    }

    @Test
    void 운영자_비활성화_SQL은_그_운영자의_모든_키를_폐기하고_발급을_막는다() {
        register("octocat");
        issue("octocat", AdminTestKey.generate().digestHex(), "30");
        issue("octocat", AdminTestKey.generate().digestHex(), "30");

        AdminRunbook.Output disabled = disable("octocat");
        AdminRunbook.Output issuedAfter =
                issue("octocat", AdminTestKey.generate().digestHex(), "30");

        assertThat(disabled.stdout()).contains("UPDATE 1", "UPDATE 2");
        assertThat(issuedAfter.stdout()).contains("INSERT 0 0");
        assertThat(unrevokedKeys()).isZero();
        assertThat(disable("octocat").stdout()).contains("UPDATE 0").doesNotContain("UPDATE 1");
    }

    @Test
    void 운영자_등록_SQL은_운영자를_등록한다() {
        AdminRunbook.Output output = runbook.run("운영자 등록 SQL", Map.of("login", quoted("octocat")));

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("INSERT 0 1");
        assertThat(jdbcTemplate.queryForList("SELECT login FROM admin_operators", String.class))
                .containsExactly("octocat");
    }
}
