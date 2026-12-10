package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 이미지 표 마이그레이션이 users를 기다리는 시간(테스트 기준 M2). 앱 컨텍스트의 DB는 이미 적용돼 있어 별도 데이터베이스를
 * 만든다. 번호는 머지 직전에 바뀌므로 설명({@value #MIGRATION_DESCRIPTION})으로 찾는다.
 */
class ProfileImageMigrationIntegrationTest extends ProfileImageIntegrationTestBase {

    private static final String MIGRATION_DESCRIPTION = "create profile images";
    private static final String DATABASE = "profile_image_migration_check";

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
    void 다른_트랜잭션이_users를_잡고_있으면_3초만_기다리고_실패한다() throws Exception {
        DataSource target = databaseDataSource();
        migrate(target, versionBefore(target));

        try (Connection holder = target.getConnection();
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.execute("LOCK TABLE users IN ROW EXCLUSIVE MODE");

            Duration waited = assertTimeoutPreemptively(Duration.ofSeconds(15), () -> {
                long startedAt = System.nanoTime();
                assertThatThrownBy(() -> migrate(target, null)).hasMessageContaining("lock timeout");
                return Duration.ofNanos(System.nanoTime() - startedAt);
            });
            holder.rollback();

            assertThat(waited).isBetween(Duration.ofMillis(2900), Duration.ofSeconds(8));
        }

        assertThat(new JdbcTemplate(target)
                        .queryForObject("SELECT to_regclass('public.profile_images')::text", String.class))
                .isNull();
    }

    private static void migrate(DataSource target, MigrationVersion untilVersion) {
        FluentConfiguration configuration = flyway(target);
        if (untilVersion != null) {
            configuration.target(untilVersion);
        }
        configuration.load().migrate();
    }

    private static MigrationVersion versionBefore(DataSource target) {
        MigrationInfo[] all = flyway(target).load().info().all();
        MigrationVersion profileImages = Arrays.stream(all)
                .filter(info -> MIGRATION_DESCRIPTION.equals(info.getDescription()))
                .map(MigrationInfo::getVersion)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("마이그레이션을 찾지 못했다: " + MIGRATION_DESCRIPTION));
        return Arrays.stream(all)
                .map(MigrationInfo::getVersion)
                .filter(version -> version != null && version.compareTo(profileImages) < 0)
                .max(Comparator.naturalOrder())
                .orElseThrow();
    }

    private static FluentConfiguration flyway(DataSource target) {
        return Flyway.configure().dataSource(target).locations("classpath:db/migration");
    }

    private DataSource databaseDataSource() {
        HikariDataSource hikari = (HikariDataSource) dataSource;
        String url = hikari.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
        return new DriverManagerDataSource(url, hikari.getUsername(), hikari.getPassword());
    }
}
