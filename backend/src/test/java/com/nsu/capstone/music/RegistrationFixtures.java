package com.nsu.capstone.music;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** AI 등록 테스트가 쓰는 곡 행. 지우는 것은 EventIntegrationTestBase가 곡 표를 지울 때 함께 한다. */
final class RegistrationFixtures {

    private static final SecureRandom RANDOM = new SecureRandom();

    private RegistrationFixtures() {}

    /** 첫 revision이 PROCESSING인 DECLARED 곡. 곡 ID를 돌려준다. */
    static UUID processingSong(JdbcTemplate jdbc, UUID artistId) {
        return processingSong(jdbc, artistId, randomBytes(4));
    }

    /** 기록된 크기와 SHA-256이 {@code content}의 것인 곡 */
    static UUID processingSong(JdbcTemplate jdbc, UUID artistId, byte[] content) {
        UUID musicId = UUID.randomUUID();
        byte[] sha256 = HexFormat.of().parseHex(Sha256.of(content).hex());
        jdbc.update("""
                INSERT INTO music (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                    is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                    upload_sha256, audio_revision, created_at)
                VALUES (?, ?, '테스트 곡', false, true, false, false, 'DECLARED', 'v1', now(), ?, 1, now())
                """, musicId, artistId, sha256);
        jdbc.update("""
                INSERT INTO music_audio_revisions (music_id, artist_id, audio_revision, object_key, audio_format,
                    size_bytes, sha256, duration_micros, processing_status, created_at)
                VALUES (?, ?, 1, ?, 'MP3', ?, ?, 58000000, 'PROCESSING', now())
                """, musicId, artistId, "private/ai-samples/" + UUID.randomUUID(), content.length, sha256);
        return musicId;
    }

    static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
