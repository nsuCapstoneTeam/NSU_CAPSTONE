package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** 재생 기록 표 {@code audio_url_issuances}의 칸과 제약(M1)과 탈퇴 트리거(W1)(ADR recommendation_generation/03 D7·D9). */
class AudioUrlIssuancesSchemaIntegrationTest extends EventIntegrationTestBase {

    private static final OffsetDateTime ISSUED_AT = OffsetDateTime.parse("2026-12-07T10:00:00+09:00");

    private static final OffsetDateTime EXPIRES_AT = ISSUED_AT.plusMinutes(10);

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
    void source가_다른_값이면_거절한다() {
        assertThatThrownBy(() -> insert("INSTANT_RECOMMENDATION", resultId, musicId, 1, ISSUED_AT, EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_audio_url_issuances_source");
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
