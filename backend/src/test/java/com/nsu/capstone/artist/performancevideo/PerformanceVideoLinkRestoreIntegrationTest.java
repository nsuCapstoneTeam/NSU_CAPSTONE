package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 17 §9 "롤백과 복원". 롤백은 앱만 되돌리고 표와 트리거는 남기므로, 앱 없이 {@code users} UPDATE만으로 탈퇴 트리거가 링크를 지워야 한다. 표만
 * 백업에서 되돌리는 절차(ADR external_links/01 설계 상세, artist_schedule/00의 절차에 신고 제외 단계를 더한 것)를 한 연결의 한 트랜잭션으로
 * 실행한다.
 */
class PerformanceVideoLinkRestoreIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String GUARD_TRIGGER = "trg_performance_video_links_insert_guard";

    @Autowired
    DataSource dataSource;

    @Test
    void 앱_없이_users_UPDATE만으로_탈퇴하면_트리거가_링크를_지운다() {
        insertYoutubeRows(artist, 3);

        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", artist.getId());

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 섞인_백업을_복원하면_ACTIVE와_SUSPENDED_아티스트의_행만_옮겨지고_가드가_켜져_있다() throws Exception {
        User suspended = newUser(UserRole.ARTIST, "restore-suspended@example.com");
        changeStatus(suspended, "SUSPENDED");
        User withdrawn = newUser(UserRole.ARTIST, "restore-withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");

        restore(
                List.of(
                        backupRow(UUID.randomUUID(), artist.getId(), "AAAAAAAAA01"),
                        backupRow(UUID.randomUUID(), suspended.getId(), "AAAAAAAAA02"),
                        backupRow(UUID.randomUUID(), withdrawn.getId(), "AAAAAAAAA03"),
                        backupRow(UUID.randomUUID(), partner.getId(), "AAAAAAAAA04"),
                        backupRow(UUID.randomUUID(), UUID.randomUUID(), "AAAAAAAAA05")),
                List.of());

        assertThat(linkRows(artist)).isOne();
        assertThat(linkRows(suspended)).isOne();
        assertThat(totalRows()).isEqualTo(2);
        assertThat(guardTriggerState()).as("삽입 가드 트리거 상태").isEqualTo("O");
    }

    @Test
    void 아티스트당_11개가_되는_백업은_전체가_롤백되고_가드는_켜진_상태다() {
        List<String> rows = new java.util.ArrayList<>();
        for (int n = 0; n < 11; n++) {
            rows.add(backupRow(UUID.randomUUID(), artist.getId(), "BBBBBBBBB%02d".formatted(n)));
        }

        assertThatThrownBy(() -> restore(rows, List.of()))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("10개");

        assertThat(totalRows()).isZero();
        assertThat(guardTriggerState()).as("롤백된 뒤의 삽입 가드 트리거 상태").isEqualTo("O");
    }

    @Test
    void 신고로_지운_링크의_id를_제외_목록으로_주면_그_링크만_복원되지_않고_목록_API에도_나오지_않는다() throws Exception {
        UUID takenDown = UUID.randomUUID();
        UUID restored = UUID.randomUUID();

        restore(
                List.of(
                        backupRow(takenDown, artist.getId(), "CCCCCCCCC01"),
                        backupRow(restored, artist.getId(), "CCCCCCCCC02")),
                List.of(takenDown));

        getLinks(artist, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(restored.toString()));
    }

    /**
     * ADR 01 설계 상세의 복원 절차. 1·2단계(임시 표와 {@code \copy})는 INSERT로 대신한다. 실패하면 전체를 롤백하고 예외를 다시 던진다.
     *
     * @param backupRows 백업의 행(VALUES 한 줄씩)
     * @param takenDownIds 신고 접수 기록에서 뽑은, 백업 뒤에 지운 링크 id
     */
    private void restore(List<String> backupRows, List<UUID> takenDownIds) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET LOCAL lock_timeout = '3s'");
                statement.execute("CREATE TEMP TABLE performance_video_links_restore (LIKE performance_video_links)"
                        + " ON COMMIT DROP");
                statement.execute("INSERT INTO performance_video_links_restore"
                        + " (id, artist_id, platform, video_id, vimeo_hash, title, created_at) VALUES "
                        + String.join(", ", backupRows));
                statement.execute("""
                        DELETE FROM performance_video_links_restore r
                        WHERE NOT EXISTS (
                            SELECT 1 FROM users u
                            WHERE u.id = r.artist_id AND u.role = 'ARTIST' AND u.status <> 'WITHDRAWN')""");
                statement.execute(
                        "SELECT 1 FROM users WHERE id IN (SELECT artist_id FROM performance_video_links_restore)"
                                + " FOR SHARE");
                statement.execute("CREATE TEMP TABLE performance_video_links_taken_down (id UUID PRIMARY KEY)"
                        + " ON COMMIT DROP");
                for (UUID id : takenDownIds) {
                    statement.execute("INSERT INTO performance_video_links_taken_down VALUES ('" + id + "')");
                }
                statement.execute("DELETE FROM performance_video_links_restore r"
                        + " USING performance_video_links_taken_down t WHERE r.id = t.id");
                statement.execute("LOCK TABLE performance_video_links IN SHARE ROW EXCLUSIVE MODE");
                statement.execute("ALTER TABLE performance_video_links DISABLE TRIGGER " + GUARD_TRIGGER);
                statement.execute("INSERT INTO performance_video_links SELECT * FROM performance_video_links_restore");
                statement.execute("""
                        DO $$
                        BEGIN
                            IF EXISTS (
                                SELECT 1 FROM performance_video_links l JOIN users u ON u.id = l.artist_id
                                WHERE u.role <> 'ARTIST' OR u.status NOT IN ('ACTIVE', 'SUSPENDED')) THEN
                                RAISE EXCEPTION '복원한 행의 사용자가 ARTIST가 아니거나 ACTIVE·SUSPENDED가 아니다';
                            END IF;
                            IF EXISTS (
                                SELECT 1 FROM performance_video_links GROUP BY artist_id HAVING count(*) > 10) THEN
                                RAISE EXCEPTION '복원으로 아티스트당 공연 영상 링크가 10개를 넘는다';
                            END IF;
                        END $$""");
                statement.execute("ALTER TABLE performance_video_links ENABLE TRIGGER " + GUARD_TRIGGER);
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private static String backupRow(UUID id, UUID artistId, String videoId) {
        return "('%s', '%s', 'YOUTUBE', '%s', NULL, '백업 영상', now())".formatted(id, artistId, videoId);
    }

    private long totalRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_links", Long.class);
    }

    private String guardTriggerState() {
        return jdbcTemplate.queryForObject(
                "SELECT tgenabled::text FROM pg_trigger WHERE tgname = ? AND tgrelid = 'performance_video_links'::regclass",
                String.class,
                GUARD_TRIGGER);
    }
}
