package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** 재생 기록 표 {@code audio_url_issuances}의 칸과 제약(M1)과 탈퇴 트리거(W1)(ADR recommendation_generation/03 D7·D9). */
class AudioUrlIssuancesSchemaIntegrationTest extends EventIntegrationTestBase {

    private static final OffsetDateTime ISSUED_AT = OffsetDateTime.parse("2026-12-07T10:00:00+09:00");

    private static final OffsetDateTime EXPIRES_AT = ISSUED_AT.plusMinutes(10);

    @Autowired
    DataSource dataSource;

    private SongRows songs;

    private User artist;

    /** 추천 결과에 들어 있는 곡 */
    private UUID resultId;

    private UUID musicId;

    @BeforeEach
    void seedResultWithOneSong() throws Exception {
        songs = new SongRows(jdbcTemplate, uuidV7Generator);
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        musicId = songs.song(artist.getId(), "곡");
        songs.revision(musicId, 1, "ACTIVE");
        resultId = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO recommendation_results
                    (id, event_id, requested_by, created_at, event_type, genres, keyphrase, mapping_version,
                     event_fingerprint, fingerprint_version)
                VALUES (?, ?, ?, now(), 'CONCERT', '{POP}', 'a pop song', 1, repeat('a', 64), 1)
                """, resultId, UUID.fromString(registeredId(validBody())), partner.getId());
        jdbcTemplate.update("""
                INSERT INTO recommendation_result_items
                    (result_id, rank, music_id, audio_revision, music_similarity, passed_conditions)
                VALUES (?, 1, ?, 1, 50, '{}')
                """, resultId, musicId);
    }

    @Test
    void 결과에_있는_곡의_발급을_기록하고_주소를_저장할_칸은_없다() {
        int inserted = insert("EVENT_RECOMMENDATION", resultId, musicId, 1, ISSUED_AT, EXPIRES_AT);

        assertThat(inserted).isEqualTo(1);
        assertThat(columnsOf("audio_url_issuances"))
                .containsExactly(
                        "id",
                        "source",
                        "user_id",
                        "recommendation_result_id",
                        "music_id",
                        "audio_revision",
                        "issued_at",
                        "expires_at");
    }

    @Test
    void source가_허용하지_않는_값이면_거절한다() {
        assertThatThrownBy(() -> insert("OTHER", resultId, musicId, 1, ISSUED_AT, EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_audio_url_issuances_source");
    }

    @Test
    void 즉시_추천의_발급은_결과_칸이_비어_있어야_기록된다() {
        int inserted = insert("INSTANT_RECOMMENDATION", null, musicId, 1, ISSUED_AT, EXPIRES_AT);

        assertThat(inserted).isEqualTo(1);
    }

    @Test
    void 즉시_추천인데_결과_칸이_있으면_거절한다() {
        assertThatThrownBy(() -> insert("INSTANT_RECOMMENDATION", resultId, musicId, 1, ISSUED_AT, EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_audio_url_issuances_instant_result");
    }

    @Test
    void 결과_칸이_빈_즉시_추천_기록은_곡이_없으면_거절한다() {
        assertThatThrownBy(() -> insert("INSTANT_RECOMMENDATION", null, UUID.randomUUID(), 1, ISSUED_AT, EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("audio_url_issuances_music_id_fkey");
    }

    @Test
    void 탈퇴하면_즉시_추천_기록도_두_경로에서_모두_지워진다() {
        User viaFunction = newUser(UserRole.EVENT_PARTNER, "via-function@example.com");
        insert("INSTANT_RECOMMENDATION", null, musicId, 1, ISSUED_AT, EXPIRES_AT);
        insertInstantFor(viaFunction);

        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", partner.getId());
        jdbcTemplate.queryForObject("SELECT withdraw_account(?)", String.class, viaFunction.getId());

        assertThat(countFor(partner)).isZero();
        assertThat(countFor(viaFunction)).isZero();
    }

    @Test
    void EVENT_RECOMMENDATION인데_결과_칸이_비면_거절한다() {
        assertThatThrownBy(() -> insert("EVENT_RECOMMENDATION", null, musicId, 1, ISSUED_AT, EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_audio_url_issuances_event_result");
    }

    @Test
    void audio_revision이_1_미만이면_거절한다() {
        assertThatThrownBy(() -> insert("EVENT_RECOMMENDATION", resultId, musicId, 0, ISSUED_AT, EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_audio_url_issuances_audio_revision");
    }

    @Test
    void 만료가_발급보다_늦지_않으면_거절한다() {
        assertThatThrownBy(() -> insert("EVENT_RECOMMENDATION", resultId, musicId, 1, ISSUED_AT, ISSUED_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_audio_url_issuances_expiry");
    }

    @Test
    void 결과에_없는_곡이면_거절한다() {
        UUID otherSong = songs.song(artist.getId(), "결과에 없는 곡");
        songs.revision(otherSong, 1, "ACTIVE");

        assertThatThrownBy(() -> insert("EVENT_RECOMMENDATION", resultId, otherSong, 1, ISSUED_AT, EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_audio_url_issuances_result_item");
    }

    @Test
    void 회원이_탈퇴하면_그_회원의_기록만_지워진다() {
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");
        insert("EVENT_RECOMMENDATION", resultId, musicId, 1, ISSUED_AT, EXPIRES_AT);
        insertFor(other, ISSUED_AT, EXPIRES_AT);

        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", partner.getId());

        assertThat(countFor(partner)).isZero();
        assertThat(countFor(other)).isEqualTo(1);
    }

    @Test
    void READ_COMMITTED가_아닌_트랜잭션의_탈퇴는_예외이고_기록이_남는다() throws Exception {
        insert("EVENT_RECOMMENDATION", resultId, musicId, 1, ISSUED_AT, EXPIRES_AT);

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            // V11의 같은 검사가 먼저 걸리지 않도록 이 트랜잭션 안에서만 끈다(롤백하면 되돌아간다)
            try (Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_withdrawal_delete_artist_profile");
                statement.execute(
                        "ALTER TABLE users DISABLE TRIGGER trg_users_erase_evidence_verification_wishes_on_withdrawal");
            }
            try (PreparedStatement update = connection.prepareStatement("UPDATE users SET status = ? WHERE id = ?")) {
                update.setString(1, "WITHDRAWN");
                update.setObject(2, partner.getId());
                assertThatThrownBy(update::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(countFor(partner)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, partner.getId()))
                .isEqualTo("ACTIVE");
    }

    private void insertFor(User user, OffsetDateTime issuedAt, OffsetDateTime expiresAt) {
        jdbcTemplate.update("""
                INSERT INTO audio_url_issuances
                    (id, source, user_id, recommendation_result_id, music_id, audio_revision, issued_at, expires_at)
                VALUES (?, 'EVENT_RECOMMENDATION', ?, ?, ?, 1, ?, ?)
                """, uuidV7Generator.generate(), user.getId(), resultId, musicId, issuedAt, expiresAt);
    }

    private void insertInstantFor(User user) {
        jdbcTemplate.update("""
                INSERT INTO audio_url_issuances
                    (id, source, user_id, recommendation_result_id, music_id, audio_revision, issued_at, expires_at)
                VALUES (?, 'INSTANT_RECOMMENDATION', ?, NULL, ?, 1, ?, ?)
                """, uuidV7Generator.generate(), user.getId(), musicId, ISSUED_AT, EXPIRES_AT);
    }

    private long countFor(User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audio_url_issuances WHERE user_id = ?", Long.class, user.getId());
    }

    private int insert(
            String source,
            UUID recommendationResultId,
            UUID music,
            long audioRevision,
            OffsetDateTime issuedAt,
            OffsetDateTime expiresAt) {
        return jdbcTemplate.update(
                """
                INSERT INTO audio_url_issuances
                    (id, source, user_id, recommendation_result_id, music_id, audio_revision, issued_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                uuidV7Generator.generate(),
                source,
                partner.getId(),
                recommendationResultId,
                music,
                audioRevision,
                issuedAt,
                expiresAt);
    }

    private List<String> columnsOf(String table) {
        return jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = ? ORDER BY ordinal_position",
                String.class,
                table);
    }
}
