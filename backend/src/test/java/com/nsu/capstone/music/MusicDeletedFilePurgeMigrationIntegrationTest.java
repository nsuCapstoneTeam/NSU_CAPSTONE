package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.zaxxer.hikari.HikariDataSource;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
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
 * 배포 전에 지운 곡의 파일 정리 칸(ADR music_upload/09 §7). 앱 컨텍스트의 DB는 이미 적용돼 있어 별도 데이터베이스를 만든다. 번호는 머지
 * 직전에 바뀔 수 있어 설명({@value #MIGRATION_DESCRIPTION})으로 찾는다.
 */
class MusicDeletedFilePurgeMigrationIntegrationTest extends EventIntegrationTestBase {

    private static final String MIGRATION_DESCRIPTION = "add music deleted file purge";
    private static final String DATABASE = "music_deleted_file_purge_migration_check";

    private final SecureRandom random = new SecureRandom();

    @Autowired
    private DataSource dataSource;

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
    void 배포_전에_지운_곡은_정리_대상이고_중단된_채_지운_곡만_문서를_남긴다() {
        DataSource target = databaseDataSource();
        migrate(target, versionBefore(target));
        JdbcTemplate jdbc = new JdbcTemplate(target);
        UUID owner = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, email, phone, role, status, created_at, updated_at)
                VALUES (?, 'purge-migration@test.local', '01000000000', 'ARTIST', 'ACTIVE', now(), now())
                """, owner);
        UUID suspendedThenRejected = insertSong(jdbc, owner, true, true);
        UUID rejected = insertSong(jdbc, owner, true, false);
        UUID liveSuspended = insertSong(jdbc, owner, false, true);

        migrate(target, null);

        assertThat(purgeColumns(jdbc, suspendedThenRejected))
                .containsEntry("objects_retain_documents", true)
                .containsEntry("objects_purged_at", null)
                .containsEntry("objects_purge_attempts", 0);
        assertThat(purgeColumns(jdbc, rejected))
                .containsEntry("objects_retain_documents", false)
                .containsEntry("objects_purged_at", null);
        assertThat(purgeColumns(jdbc, liveSuspended)).containsEntry("objects_retain_documents", false);
    }

    private UUID insertSong(JdbcTemplate jdbc, UUID owner, boolean isDeleted, boolean isSuspended) {
        UUID id = UUID.randomUUID();
        byte[] sha256 = new byte[32];
        random.nextBytes(sha256);
        jdbc.update("""
                INSERT INTO music (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                    is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                    upload_sha256, audio_revision, created_at, suspended_at, deleted_at, deleted_reason)
                VALUES (?, ?, 'Night Drive', false, true, false, false, 'DECLARED', 'v1', now(), ?, 1, now(),
                    CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END,
                    CASE WHEN ? THEN 'AI_INPUT_REJECTED' END)
                """, id, owner, sha256, isSuspended, isDeleted, isDeleted);
        return id;
    }

    private static Map<String, Object> purgeColumns(JdbcTemplate jdbc, UUID musicId) {
        return jdbc.queryForMap(
                "SELECT objects_retain_documents, objects_purged_at, objects_purge_attempts FROM music WHERE id = ?",
                musicId);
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
        MigrationVersion purge = Arrays.stream(all)
                .filter(info -> MIGRATION_DESCRIPTION.equals(info.getDescription()))
                .map(MigrationInfo::getVersion)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("마이그레이션을 찾지 못했다: " + MIGRATION_DESCRIPTION));
        return Arrays.stream(all)
                .map(MigrationInfo::getVersion)
                .filter(version -> version != null && version.compareTo(purge) < 0)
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
