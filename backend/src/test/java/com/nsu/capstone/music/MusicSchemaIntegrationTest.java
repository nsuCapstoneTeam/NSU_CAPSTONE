package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** V19 곡 테이블의 DB 제약(ADR music_upload/04 §4) */
class MusicSchemaIntegrationTest extends EventIntegrationTestBase {

    private final SecureRandom random = new SecureRandom();

    private User artist;

    private UUID verificationId;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "music-schema-artist@example.com");
        verificationId = identityVerification(artist);
    }

    /** 곡 테이블이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteMusicRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 곡의_권리_근거에_맞게_신고와_동의_칸이_모두_있거나_모두_없어야_한다() {
        assertRejectedBy("ck_music_rights_basis", "music", with(declaredSong(), "rights_basis", "SELF"));
        assertRejectedBy("ck_music_declarations_by_basis", "music", with(declaredSong(), "is_cover", null));
        assertRejectedBy("ck_music_declarations_by_basis", "music", with(declaredSong(), "rights_warranted_at", null));
        assertRejectedBy("ck_music_declarations_by_basis", "music", with(seedSong(), "is_cover", false));

        insert("music", declaredSong());
        insert("music", with(declaredSong(), "rights_basis", "VERIFIED"));
        insert("music", seedSong());
    }

    @Test
    void 등록_칸_다섯은_모두_있거나_모두_없고_등록부와_등록증_키는_정한_값이다() {
        assertRejectedBy(
                "ck_music_registration_all_or_none", "music", with(declaredSong(), "registration_number", "DEMO-1"));
        assertRejectedBy(
                "ck_music_registration_all_or_none",
                "music",
                with(registeredSong(), "registration_certificate_key", null));
        assertRejectedBy(
                "ck_music_registration_registry", "music", with(registeredSong(), "registration_registry", "KOMCA"));
        assertRejectedBy(
                "ck_music_registration_certificate_key",
                "music",
                with(registeredSong(), "registration_certificate_key", "private/ai-samples/" + UUID.randomUUID()));

        Map<String, Object> first = registeredSong();
        insert("music", first);
        assertRejectedBy(
                "uk_music_registration_certificate_key",
                "music",
                with(registeredSong(), "registration_certificate_key", first.get("registration_certificate_key")));
        insert("music", with(registeredSong(), "registration_registry", "COPYRIGHT_COMMISSION"));
    }

    @Test
    void 곡은_있는_회원의_것이고_남의_본인확인_기록을_가리킬_수_없다() {
        assertRejectedBy("fk_music_artist", "music", with(declaredSong(), "artist_id", uuidV7Generator.generate()));
        UUID otherVerification =
                identityVerification(newUser(UserRole.ARTIST, "music-schema-other@example.com"));

        assertRejectedBy(
                "fk_music_registration_identity_owner",
                "music",
                with(registeredSong(), "registration_identity_verification_id", otherVerification));
        insert("music", registeredSong());
    }

    @Test
    void 한_아티스트의_남아_있는_곡끼리는_같은_파일과_같은_등록번호를_쓸_수_없다() {
        Map<String, Object> first = registeredSong();
        insert("music", first);

        assertRejectedBy(
                "uk_music_artist_upload_sha256",
                "music",
                with(declaredSong(), "upload_sha256", first.get("upload_sha256")));
        assertRejectedBy(
                "uk_music_artist_registration_number",
                "music",
                with(registeredSong(), "registration_number", first.get("registration_number")));

        User other = newUser(UserRole.ARTIST, "music-schema-other@example.com");
        Map<String, Object> others = with(registeredSong(), "artist_id", other.getId());
        others.put("registration_identity_verification_id", identityVerification(other));
        insert("music", sameFileAndNumber(others, first));

        jdbcTemplate.update("UPDATE music SET deleted_at = now() WHERE id = ?", first.get("id"));
        insert("music", sameFileAndNumber(registeredSong(), first));
    }

    private static Map<String, Object> sameFileAndNumber(Map<String, Object> row, Map<String, Object> source) {
        row.put("upload_sha256", source.get("upload_sha256"));
        row.put("registration_number", source.get("registration_number"));
        return row;
    }

    private Map<String, Object> registeredSong() {
        Map<String, Object> row = declaredSong();
        row.put("registration_number", "DEMO-" + UUID.randomUUID().toString().substring(0, 20));
        row.put("registration_matched_at", Timestamp.from(NOW));
        row.put("registration_identity_verification_id", verificationId);
        row.put("registration_certificate_key", "private/rights-evidence/" + UUID.randomUUID());
        row.put("registration_registry", "DEMO");
        return row;
    }

    private UUID identityVerification(User owner) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO identity_verification_attempts (id, user_id, status, created_at, expires_at, closed_at)
                VALUES (?, ?, 'VERIFIED', now(), now() + interval '15 minutes', now())
                """, attemptId, owner.getId());
        UUID id = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO identity_verifications (id, user_id, attempt_id, source, verified_at)
                VALUES (?, ?, ?, 'SANDBOX', now())
                """, id, owner.getId(), attemptId);
        return id;
    }

    private Map<String, Object> declaredSong() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", uuidV7Generator.generate());
        row.put("artist_id", artist.getId());
        row.put("title", "Night Drive");
        row.put("is_cover", false);
        row.put("is_own_composition", true);
        row.put("has_third_party_rights", false);
        row.put("is_collectively_managed", false);
        row.put("rights_basis", "DECLARED");
        row.put("rights_warranty_version", "v1");
        row.put("rights_warranted_at", Timestamp.from(NOW));
        row.put("upload_sha256", sha256());
        row.put("audio_revision", 1L);
        row.put("created_at", Timestamp.from(NOW));
        return row;
    }

    private Map<String, Object> seedSong() {
        Map<String, Object> row = declaredSong();
        row.put("rights_basis", "DEMO_SEED");
        row.put("is_cover", null);
        row.put("is_own_composition", null);
        row.put("has_third_party_rights", null);
        row.put("is_collectively_managed", null);
        row.put("rights_warranty_version", null);
        row.put("rights_warranted_at", null);
        return row;
    }

    private byte[] sha256() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return bytes;
    }

    private static Map<String, Object> with(Map<String, Object> row, String column, Object value) {
        row.put(column, value);
        return row;
    }

    private void insert(String table, Map<String, Object> row) {
        String columns = String.join(", ", row.keySet());
        String marks = String.join(", ", Collections.nCopies(row.size(), "?"));
        jdbcTemplate.update(
                "INSERT INTO " + table + " (" + columns + ") VALUES (" + marks + ")", row.values().toArray());
    }

    private void assertRejectedBy(String constraintName, String table, Map<String, Object> row) {
        assertThatThrownBy(() -> insert(table, row))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraintName);
    }
}
