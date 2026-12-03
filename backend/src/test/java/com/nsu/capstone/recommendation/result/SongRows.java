package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.identity.support.UuidV7Generator;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** 곡 표({@code music}, {@code music_audio_revisions})의 시험 행. 지우는 것은 {@code EventIntegrationTestBase}가 한다. */
final class SongRows {

    private final JdbcTemplate jdbc;
    private final UuidV7Generator ids;

    SongRows(JdbcTemplate jdbc, UuidV7Generator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /** 아티스트가 올린(DECLARED) 곡 하나. 음원 revision은 {@link #revision}으로 더한다. */
    UUID song(UUID artistId, String title) {
        UUID musicId = ids.generate();
        jdbc.update("""
                INSERT INTO music
                    (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                     is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                     upload_sha256, audio_revision, created_at)
                VALUES (?, ?, ?, FALSE, TRUE, FALSE, FALSE, 'DECLARED', 'v1', now(),
                        sha256(convert_to(CAST(? AS text), 'UTF8')), 1, now())
                """, musicId, artistId, title, musicId);
        return musicId;
    }

    void revision(UUID musicId, long audioRevision, String processingStatus) {
        jdbc.update("""
                INSERT INTO music_audio_revisions
                    (music_id, artist_id, audio_revision, object_key, audio_format, size_bytes, sha256,
                     duration_micros, processing_status, created_at)
                SELECT id, artist_id, ?, 'private/ai-samples/' || gen_random_uuid(), 'MP3', 1, upload_sha256, 1, ?, now()
                FROM music WHERE id = ?
                """, audioRevision, processingStatus, musicId);
        jdbc.update(
                "UPDATE music SET audio_revision = GREATEST(audio_revision, ?) WHERE id = ?", audioRevision, musicId);
    }
}
