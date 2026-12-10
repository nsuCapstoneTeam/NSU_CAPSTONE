package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * NSU-191 전에 만든 행의 새 열 값(ADR event_management/07 결정 9, 08 결정 8). 별도 데이터베이스에 NSU-191
 * 마이그레이션 직전까지 적용해 행을 넣은 뒤 나머지를 적용한다. 번호는 머지 직전에 바뀌므로 설명으로 찾는다.
 */
@DisplayName("장소 종류·버전 열 마이그레이션")
class EventSearchColumnsMigrationIntegrationTest extends EventIntegrationTestBase {

    private static final String FIRST_DESCRIPTION = "add event venue type";
    private static final String DATABASE = "event_search_columns_migration_check";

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
    @DisplayName("이미 있는 행사는 장소 종류가 NULL이고 revision이 0이다")
    void existingEventsGetNoVenueTypeAndRevisionZero() {
        DataSource target = databaseDataSource();
        Flyway.configure()
                .dataSource(target)
                .target(versionBeforeNsu191(target))
                .load()
                .migrate();
        JdbcTemplate jdbc = new JdbcTemplate(target);
        insertEvent(jdbc);

        Flyway.configure().dataSource(target).load().migrate();

        Map<String, Object> row = jdbc.queryForMap("SELECT venue_type, revision FROM events");
        assertThat(row.get("venue_type")).isNull();
        assertThat(row.get("revision")).isEqualTo(0L);
    }

    private static MigrationVersion versionBeforeNsu191(DataSource target) {
        MigrationInfo[] all =
                Flyway.configure().dataSource(target).load().info().all();
        MigrationVersion first = Arrays.stream(all)
                .filter(info -> FIRST_DESCRIPTION.equals(info.getDescription()))
                .map(MigrationInfo::getVersion)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("마이그레이션을 찾지 못했다: " + FIRST_DESCRIPTION));
        return Arrays.stream(all)
                .map(MigrationInfo::getVersion)
                .filter(version -> version != null && version.compareTo(first) < 0)
                .max(Comparator.naturalOrder())
                .orElseThrow();
    }

    private static void insertEvent(JdbcTemplate jdbc) {
        UUID owner = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, email, phone, role, status, created_at, updated_at)
                VALUES (?, 'migration-owner@test.local', '01000000000', 'EVENT_PARTNER', 'ACTIVE', now(), now())
                """, owner);
        jdbc.update("""
                INSERT INTO events (
                    id, event_partner_id, status, name, event_type, start_at, end_at,
                    performance_minutes, venue, region_code, genres, budget_min, budget_max,
                    expected_audience, description, visibility, created_at, updated_at,
                    idempotency_key, request_hash
                ) VALUES (
                    ?, ?, 'OPEN', '행사', 'CONCERT', '2026-11-06T09:00:00Z', '2026-11-06T10:00:00Z',
                    40, '장소', '11680', '{POP}', 0, 0,
                    1, '설명', 'PUBLIC', now(), now(), ?, ?
                )
                """, UUID.randomUUID(), owner, UUID.randomUUID(), "a".repeat(64));
    }

    private DataSource databaseDataSource() {
        HikariDataSource hikari = (HikariDataSource) dataSource;
        String url = hikari.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
        return new DriverManagerDataSource(url, hikari.getUsername(), hikari.getPassword());
    }
}
