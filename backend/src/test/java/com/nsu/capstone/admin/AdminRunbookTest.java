package com.nsu.capstone.admin;

import static com.nsu.capstone.admin.AdminRunbook.quoted;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** runbook의 운영자·키 SQL을 실제 PostgreSQL에서 돌린다(ADR admin_system/00 5번 "테스트 기준"). */
class AdminRunbookTest extends AdminIntegrationTestBase {

    private static final long GATE = 80_094L;

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DataSource dataSource;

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

    /** 일광절약시간이 있는 세션에서 `90 days`는 가을 시계 변경을 끼면 2161시간이다. 그런 키가 저장되면 UTC 세션의 폐기 UPDATE가 CHECK에 걸린다. */
    @Test
    void 가을_시계_변경을_낀_세션에서_90일_더하기로_넣은_키도_UTC_세션의_폐기를_막지_못한다() {
        register("octocat");

        AdminRunbook.Output issued = insertKeyInNewYork("2026-10-01 12:00:00+00", "INTERVAL '90 days'");
        AdminRunbook.Output revoked =
                runbook.runSql("SET TIME ZONE 'UTC';\nUPDATE admin_api_keys SET revoked_at = now();");

        assertThat(revoked.stderr()).isEmpty();
        assertThat(issued.stderr()).contains("ck_admin_api_keys_lifetime");
    }

    @Test
    void 봄_시계_변경을_낀_세션에서도_2160시간_키는_저장된다() {
        register("octocat");

        AdminRunbook.Output issued = insertKeyInNewYork("2026-02-01 12:00:00+00", "make_interval(hours => 2160)");

        assertThat(issued.stderr()).isEmpty();
        assertThat(issued.stdout()).contains("INSERT 0 1");
    }

    private AdminRunbook.Output insertKeyInNewYork(String createdAt, String lifetime) {
        return runbook.runSql("""
                SET TIME ZONE 'America/New_York';
                INSERT INTO admin_api_keys (id, operator_login, key_digest, created_at, expires_at)
                VALUES (uuidv7(), 'octocat', decode('%s', 'hex'), '%s', '%s'::timestamptz + %s);
                """.formatted(AdminTestKey.generate().digestHex(), createdAt, createdAt, lifetime));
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

    /** 먼저 실행한 블록을 COMMIT 앞에서 붙잡아 두고 다른 블록을 두 번째 연결로 겹쳐 실행한다. */
    @ParameterizedTest
    @ValueSource(strings = {"키 발급 SQL", "운영자 비활성화 SQL"})
    void 발급과_비활성화가_겹쳐도_비활성_운영자에게_폐기되지_않은_키가_남지_않는다(String firstHeading) throws Exception {
        register("octocat");
        String issue = AdminRunbook.withValues(
                AdminRunbook.block("키 발급 SQL"),
                Map.of(
                        "login", quoted("octocat"),
                        "digest", quoted(AdminTestKey.generate().digestHex()),
                        "days", "30"));
        String disable =
                AdminRunbook.withValues(AdminRunbook.block("운영자 비활성화 SQL"), Map.of("login", quoted("octocat")));
        boolean issueFirst = firstHeading.equals("키 발급 SQL");
        String held = (issueFirst ? issue : disable)
                .replace("COMMIT;", "SELECT pg_advisory_xact_lock(" + GATE + ");\nCOMMIT;");

        Future<AdminRunbook.Output> holding;
        Future<AdminRunbook.Output> overlapping;
        try (ExecutorService executor = Executors.newFixedThreadPool(2);
                Connection gate = dataSource.getConnection();
                Statement statement = gate.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(" + GATE + ")");
            try {
                holding = executor.submit(() -> runbook.runSql(held));
                awaitUntil(() -> lockWaiters() == 1);
                Future<AdminRunbook.Output> second =
                        executor.submit(() -> runbook.runSql(issueFirst ? disable : issue));
                overlapping = second;
                awaitUntil(() -> second.isDone() || lockWaiters() == 2);
            } finally {
                statement.execute("SELECT pg_advisory_unlock(" + GATE + ")");
            }
        }

        assertThat(holding.get().stderr()).isEmpty();
        assertThat(overlapping.get().stderr()).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_operators WHERE disabled_at IS NOT NULL", Integer.class))
                .isOne();
        assertThat(unrevokedKeys()).isZero();
    }

    private int lockWaiters() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class);
    }

    /** 잠금 대기 상태를 DB에 물어 확인한다. runbook의 lock_timeout(5초)보다 짧게 기다린다. */
    private static void awaitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("겹침이 4초 안에 만들어지지 않았다").isLessThan(deadline);
            Thread.sleep(10);
        }
    }

    @Test
    void 예시_값을_바꾸지_않고_실행하면_DB가_거절하거나_아무것도_바꾸지_않는다() {
        register("octocat");
        issue("octocat", AdminTestKey.generate().digestHex(), "30");
        String before = operatorAndKeyRows();

        runbook.run("운영자 등록 SQL", Map.of());
        runbook.run("키 발급 SQL", Map.of());
        AdminRunbook.Output exampleDigest = runbook.run("키 발급 SQL", Map.of("login", quoted("octocat")));
        runbook.run("키 폐기 SQL", Map.of());
        runbook.run("운영자 비활성화 SQL", Map.of());

        assertThat(operatorAndKeyRows()).isEqualTo(before);
        assertThat(exampleDigest.exitCode()).as(exampleDigest.stdout()).isNotZero();
    }

    private String operatorAndKeyRows() {
        return jdbcTemplate.queryForObject(
                "SELECT (SELECT string_agg(o::text, ';' ORDER BY o.login) FROM admin_operators o) || ' | '"
                        + " || (SELECT string_agg(k::text, ';' ORDER BY k.id) FROM admin_api_keys k)",
                String.class);
    }

    @Test
    void 키_조회와_키가_샜을_때_SQL은_그_키의_기록을_돌려준다() {
        register("octocat");
        issue("octocat", AdminTestKey.generate().digestHex(), "30");
        UUID keyId = onlyKeyId();
        UUID requestId = UUID.randomUUID();
        insertRecord("GET /api/admin/v1/artists/{artistId}", requestId, "2026-12-01T10:30:00+09:00");

        AdminRunbook.Output keys = runbook.run("키 조회", Map.of("login", quoted("octocat")));
        AdminRunbook.Output leaked = runbook.run("키가 샜을 때", Map.of("key_id", quoted(keyId)));

        assertThat(keys.stderr()).isEmpty();
        assertThat(keys.stdout()).contains(keyId.toString(), "(1 row)");
        assertThat(leaked.stderr()).isEmpty();
        assertThat(leaked.stdout()).contains(requestId.toString());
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
