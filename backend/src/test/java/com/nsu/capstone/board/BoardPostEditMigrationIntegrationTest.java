package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 수정 시각 열 마이그레이션(V35)의 부분 적용(14 게시판 API §10, ADR board_posts/02 "V35 DDL 스케치"). Flyway는 파일과 기록 행을
 * 다른 연결에서 커밋하므로, 열만 남고 기록이 없는 DB를 별도 데이터베이스에 만든다. 번호는 머지 직전에 바뀌므로 설명으로 찾는다.
 */
class BoardPostEditMigrationIntegrationTest extends BoardPostIntegrationTestBase {

    private static final String MIGRATION_DESCRIPTION = "add board post edited at";
    private static final String DATABASE = "board_post_edit_migration_check";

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
    void 열만_같은_정의로_남아_있으면_마이그레이션은_성공하고_기록이_남으며_미리_넣은_값이_그대로다() throws Exception {
        DataSource target = databaseDataSource();
        migrate(target, versionBefore(target));
        JdbcTemplate db = new JdbcTemplate(target);
        db.execute("ALTER TABLE board_posts ADD COLUMN edited_at TIMESTAMPTZ");
        UUID postId = insertPostWithEditedAt(target, "2026-10-18T01:00:00.123456Z");

        migrate(target, null);

        assertThat(db.queryForObject(
                        "SELECT count(*) FROM flyway_schema_history WHERE description = ? AND success",
                        Integer.class,
                        MIGRATION_DESCRIPTION))
                .isEqualTo(1);
        assertThat(db.queryForObject(
                        "SELECT edited_at FROM board_posts WHERE id = ?", OffsetDateTime.class, postId)
                        .toInstant())
                .isEqualTo(OffsetDateTime.parse("2026-10-18T01:00:00.123456Z").toInstant());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "TIMESTAMP",
                "TIMESTAMPTZ(0)",
                "TIMESTAMPTZ(3)",
                "TIMESTAMPTZ NOT NULL",
                "TIMESTAMPTZ DEFAULT now()",
                "DATE"
            })
    void 열의_정의가_다르면_마이그레이션이_실패하고_기록이_없다(String definition) {
        DataSource target = databaseDataSource();
        migrate(target, versionBefore(target));
        JdbcTemplate db = new JdbcTemplate(target);
        db.execute("ALTER TABLE board_posts ADD COLUMN edited_at " + definition);

        assertThatThrownBy(() -> migrate(target, null)).hasMessageContaining("edited_at 정의가 V35와 다르다");

        assertThat(db.queryForObject(
                        "SELECT count(*) FROM flyway_schema_history WHERE description = ?",
                        Integer.class,
                        MIGRATION_DESCRIPTION))
                .isZero();
    }

    /** 작성자 행 없이 넣는다. 이 확인은 열의 값만 본다. */
    private static UUID insertPostWithEditedAt(DataSource target, String editedAt) throws Exception {
        UUID id = UUID.randomUUID();
        try (Connection connection = target.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("SET session_replication_role = replica");
            statement.execute("INSERT INTO board_posts (id, author_id, category, title, body, created_at,"
                    + " idempotency_key, request_hash, edited_at) VALUES ('" + id + "', '" + UUID.randomUUID()
                    + "', 'FREE', '제목', '본문', now(), '" + UUID.randomUUID() + "', repeat('a', 64), '" + editedAt
                    + "')");
        }
        return id;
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
        MigrationVersion edit = Arrays.stream(all)
                .filter(info -> MIGRATION_DESCRIPTION.equals(info.getDescription()))
                .map(MigrationInfo::getVersion)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("마이그레이션을 찾지 못했다: " + MIGRATION_DESCRIPTION));
        return Arrays.stream(all)
                .map(MigrationInfo::getVersion)
                .filter(version -> version != null && version.compareTo(edit) < 0)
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
