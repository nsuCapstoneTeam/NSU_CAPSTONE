package com.nsu.capstone.partner.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 배열 CHECK 보강 마이그레이션이 데이터가 있는 DB에서 하는 일(ADR event_partner_profile/01). 같은 컨테이너에 별도
 * 데이터베이스를 만들어 이 마이그레이션 직전 버전까지 적용하고 행을 넣은 뒤 이 마이그레이션을 적용한다. 번호는 머지
 * 직전에 바뀌므로, 번호가 아니라 설명({@value #MIGRATION_DESCRIPTION})으로 찾는다.
 */
@DisplayName("EVENT_PARTNER 프로필 배열 CHECK 보강 마이그레이션")
class EventPartnerProfileArrayChecksMigrationIntegrationTest extends EventPartnerProfileIntegrationTestBase {

    private static final String MIGRATION_DESCRIPTION = "harden event partner profile array checks";
    private static final String DATABASE = "event_partner_array_checks_migration_check";

    @Autowired
    DataSource dataSource;

    @BeforeEach
    void createDatabase() {
        dropDatabase();
        jdbcTemplate.execute("CREATE DATABASE " + DATABASE);
    }

    @AfterEach
    void dropDatabase() {
        jdbcTemplate.execute("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
    }

    @Test
    @DisplayName("다른 트랜잭션이 표를 잡고 있으면 lock_timeout(3초)만큼만 기다린 뒤 실패하며 아무것도 바뀌지 않는다")
    void failsWithinTheLockTimeoutWhenAnotherTransactionHoldsTheTable() throws Exception {
        DataSource target = databaseDataSource();
        migrate(target, versionBeforeHardening(target));
        JdbcTemplate jdbc = new JdbcTemplate(target);
        insertProfile(jdbc, "ARRAY['CONCERT']", "ARRAY['11']");
        Snapshot before = snapshot(jdbc);

        try (Connection holder = target.getConnection()) {
            holder.setAutoCommit(false);
            holder.createStatement().execute("LOCK TABLE event_partner_profiles IN ROW EXCLUSIVE MODE");

            Duration waited = assertTimeoutPreemptively(Duration.ofSeconds(15), () -> {
                long startedAt = System.nanoTime();
                assertThatThrownBy(() -> migrate(target, null)).hasMessageContaining("lock timeout");
                return Duration.ofNanos(System.nanoTime() - startedAt);
            });
            holder.rollback();
            assertThat(waited)
                    .as("lock_timeout 3초가 지나서 실패해야 하고, 5초처럼 길게 바뀌면 안 된다")
                    .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
        }

        assertThat(snapshot(jdbc)).isEqualTo(before);
    }

    @Test
    @DisplayName("정상 행은 그대로 남고 이 표의 CHECK는 모두 검증된 상태가 된다")
    void keepsValidRowsAndValidatesEveryCheck() {
        DataSource target = databaseDataSource();
        migrate(target, versionBeforeHardening(target));
        JdbcTemplate jdbc = new JdbcTemplate(target);
        insertProfile(jdbc, "ARRAY['CONCERT','WEDDING','OTHER']", "ARRAY['11','11680','36']");
        insertProfile(jdbc, "ARRAY[]::varchar[]", "ARRAY[]::varchar[]");
        List<Map<String, Object>> before = snapshot(jdbc).profiles();

        // 최신까지 올리면 뒤 버전이 이 표에 열을 더할 때 보강과 무관하게 행 비교가 깨진다
        migrate(target, hardeningVersion(target));

        Snapshot after = snapshot(jdbc);
        assertThat(after.profiles()).isEqualTo(before);
        assertThat(after.constraints())
                .extracting(constraint -> constraint.get("conname"))
                .contains("ck_event_partner_profiles_event_types_distinct");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pg_constraint "
                                + "WHERE conrelid = 'event_partner_profiles'::regclass AND contype = 'c' "
                                + "AND NOT convalidated",
                        Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("지역 null 원소 행이 있으면 실패하고 아무것도 바뀌지 않는다")
    void failsAndChangesNothingWhenARowHasANullRegion() {
        assertFailsUnchanged("ARRAY['CONCERT']", "ARRAY['11,26',NULL]", "ck_event_partner_profiles_region_codes");
    }

    @Test
    @DisplayName("행사 종류 중복 행이 있으면 실패하고 아무것도 바뀌지 않는다")
    void failsAndChangesNothingWhenARowHasDuplicateEventTypes() {
        assertFailsUnchanged(
                "ARRAY['CONCERT','CONCERT']", "ARRAY['11']", "ck_event_partner_profiles_event_types_distinct");
    }

    private void assertFailsUnchanged(String eventTypes, String regionCodes, String constraint) {
        DataSource target = databaseDataSource();
        migrate(target, versionBeforeHardening(target));
        JdbcTemplate jdbc = new JdbcTemplate(target);
        insertProfile(jdbc, "ARRAY['WEDDING']", "ARRAY['26']");
        insertProfile(jdbc, eventTypes, regionCodes);
        Snapshot before = snapshot(jdbc);

        assertThatThrownBy(() -> migrate(target, null))
                .hasMessageContaining("\"" + constraint + "\"")
                .hasMessageContaining("is violated by some row");

        assertThat(snapshot(jdbc)).isEqualTo(before);
    }

    /** 제약 정의, 프로필 행, Flyway 이력. 실패한 마이그레이션 앞뒤가 같아야 한다. */
    private record Snapshot(
            List<Map<String, Object>> constraints,
            List<Map<String, Object>> profiles,
            List<Map<String, Object>> history) {}

    private static Snapshot snapshot(JdbcTemplate jdbc) {
        return new Snapshot(
                jdbc.queryForList("""
                        SELECT conname, pg_get_constraintdef(oid) AS definition, convalidated
                        FROM pg_constraint
                        WHERE conrelid = 'event_partner_profiles'::regclass
                        ORDER BY conname
                        """),
                jdbc.queryForList("SELECT p::text AS profile FROM event_partner_profiles p ORDER BY user_id"),
                jdbc.queryForList("SELECT version, success FROM flyway_schema_history ORDER BY installed_rank"));
    }

    private static void migrate(DataSource target, MigrationVersion untilVersion) {
        FluentConfiguration configuration =
                Flyway.configure().dataSource(target).locations("classpath:db/migration");
        if (untilVersion != null) {
            configuration.target(untilVersion);
        }
        configuration.load().migrate();
    }

    private static MigrationVersion hardeningVersion(DataSource target) {
        return Arrays.stream(allMigrations(target))
                .filter(info -> MIGRATION_DESCRIPTION.equals(info.getDescription()))
                .map(MigrationInfo::getVersion)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("마이그레이션을 찾지 못했다: " + MIGRATION_DESCRIPTION));
    }

    /** 보강 마이그레이션 바로 앞 버전. 번호를 적지 않아 번호가 바뀌어도, 중간 번호가 비어 있어도 맞다. */
    private static MigrationVersion versionBeforeHardening(DataSource target) {
        MigrationVersion hardening = hardeningVersion(target);
        return Arrays.stream(allMigrations(target))
                .map(MigrationInfo::getVersion)
                .filter(version -> version != null && version.compareTo(hardening) < 0)
                .max(Comparator.naturalOrder())
                .orElseThrow();
    }

    private static MigrationInfo[] allMigrations(DataSource target) {
        return Flyway.configure()
                .dataSource(target)
                .locations("classpath:db/migration")
                .load()
                .info()
                .all();
    }

    private static void insertProfile(JdbcTemplate jdbc, String eventTypes, String regionCodes) {
        UUID owner = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, email, phone, role, status, created_at, updated_at)
                VALUES (?, ?, '01000000000', 'EVENT_PARTNER', 'ACTIVE', now(), now())
                """, owner, owner + "@test.local");
        jdbc.update("""
                INSERT INTO event_partner_profiles (user_id, name, event_types, region_codes, updated_at)
                VALUES (?, '이름', %s, %s, now())
                """.formatted(eventTypes, regionCodes), owner);
    }

    private DataSource databaseDataSource() {
        HikariDataSource hikari = (HikariDataSource) dataSource;
        String url = hikari.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
        return new DriverManagerDataSource(url, hikari.getUsername(), hikari.getPassword());
    }
}
