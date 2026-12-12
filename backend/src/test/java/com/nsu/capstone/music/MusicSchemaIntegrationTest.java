package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.ConnectionCallback;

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
        UUID otherVerification = identityVerification(newUser(UserRole.ARTIST, "music-schema-other@example.com"));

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

        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?",
                first.get("id"));
        insert("music", sameFileAndNumber(registeredSong(), first));
    }

    @Test
    void 음원_revision은_곡_소유자의_MP3_파일이고_ACTIVE는_곡마다_하나다() {
        assertRejectedBy("ck_music_upload_sha256", "music", with(declaredSong(), "upload_sha256", new byte[31]));
        assertRejectedBy("ck_music_audio_revision", "music", with(declaredSong(), "audio_revision", 0L));
        Map<String, Object> song = declaredSong();
        insert("music", song);
        Object otherArtist =
                newUser(UserRole.ARTIST, "music-schema-other@example.com").getId();

        String table = "music_audio_revisions";
        assertRejectedBy(
                "fk_music_audio_revisions_music_owner", table, with(revision(song, 1), "artist_id", otherArtist));
        assertRejectedBy(
                "ck_music_audio_revisions_object_key",
                table,
                with(revision(song, 1), "object_key", "private/rights-evidence/" + UUID.randomUUID()));
        assertRejectedBy("ck_music_audio_revisions_format", table, with(revision(song, 1), "audio_format", "WAV"));
        assertRejectedBy("ck_music_audio_revisions_size", table, with(revision(song, 1), "size_bytes", 0L));
        assertRejectedBy("ck_music_audio_revisions_size", table, with(revision(song, 1), "size_bytes", 10_485_761L));
        assertRejectedBy("ck_music_audio_revisions_sha256", table, with(revision(song, 1), "sha256", new byte[33]));
        assertRejectedBy("ck_music_audio_revisions_revision", table, revision(song, 0));
        assertRejectedBy("ck_music_audio_revisions_duration", table, with(revision(song, 1), "duration_micros", 0L));
        assertRejectedBy(
                "ck_music_audio_revisions_status", table, with(revision(song, 1), "processing_status", "READY"));

        Map<String, Object> active = with(revision(song, 1), "processing_status", "ACTIVE");
        active.put("size_bytes", 10_485_760L);
        insert(table, active);
        assertRejectedBy("pk_music_audio_revisions", table, revision(song, 1));
        assertRejectedBy(
                "uk_music_audio_revisions_active", table, with(revision(song, 2), "processing_status", "ACTIVE"));
        assertRejectedBy(
                "uk_music_audio_revisions_object_key",
                table,
                with(revision(song, 2), "object_key", active.get("object_key")));
        insert(table, with(revision(song, 2), "processing_status", "FAILED"));
    }

    private Map<String, Object> revision(Map<String, Object> song, long number) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("music_id", song.get("id"));
        row.put("artist_id", song.get("artist_id"));
        row.put("audio_revision", number);
        row.put("object_key", "private/ai-samples/" + UUID.randomUUID());
        row.put("audio_format", "MP3");
        row.put("size_bytes", 1L);
        row.put("sha256", sha256());
        row.put("duration_micros", 58_000_000L);
        row.put("processing_status", "PROCESSING");
        row.put("created_at", Timestamp.from(NOW));
        return row;
    }

    @Test
    void 이용허락서는_곡_소유자의_PDF_JPEG_PNG_5MiB_이하_파일이다() {
        Map<String, Object> song = declaredSong();
        insert("music", song);
        Object otherArtist =
                newUser(UserRole.ARTIST, "music-schema-other@example.com").getId();

        String table = "music_rights_licenses";
        assertRejectedBy("fk_music_rights_licenses_music_owner", table, with(license(song), "artist_id", otherArtist));
        assertRejectedBy(
                "ck_music_rights_licenses_object_key",
                table,
                with(license(song), "object_key", "private/ai-samples/" + UUID.randomUUID()));
        assertRejectedBy("ck_music_rights_licenses_format", table, with(license(song), "format", "GIF"));
        assertRejectedBy("ck_music_rights_licenses_size", table, with(license(song), "size_bytes", 0L));
        assertRejectedBy("ck_music_rights_licenses_size", table, with(license(song), "size_bytes", 5_242_881L));
        assertRejectedBy("ck_music_rights_licenses_sha256", table, with(license(song), "sha256", new byte[31]));

        Map<String, Object> first = with(license(song), "size_bytes", 5_242_880L);
        insert(table, first);
        assertRejectedBy(
                "uk_music_rights_licenses_object_key",
                table,
                with(license(song), "object_key", first.get("object_key")));
        insert(table, with(license(song), "format", "JPEG"));
        insert(table, with(license(song), "format", "PNG"));
    }

    @Test
    void 삭제_시각과_삭제_사유는_함께_있거나_함께_없어야_한다() {
        assertRejectedBy(
                "ck_music_deleted_reason_pair", "music", with(declaredSong(), "deleted_at", Timestamp.from(NOW)));
        assertRejectedBy(
                "ck_music_deleted_reason_pair", "music", with(declaredSong(), "deleted_reason", "AI_INPUT_REJECTED"));

        insert("music", with(deletedSong(), "deleted_reason", "AI_INPUT_REJECTED"));
    }

    private Map<String, Object> deletedSong() {
        return with(declaredSong(), "deleted_at", Timestamp.from(NOW));
    }

    /** 탈퇴는 본인확인 기록을 지우면서 삭제한 곡의 참조만 비운다. 등록증 키는 정리 작업이 보도록 남는다(NSU-167). */
    @Test
    void 삭제한_곡만_등록_칸에서_본인확인_참조를_비울_수_있다() {
        assertRejectedBy(
                "ck_music_registration_all_or_none",
                "music",
                with(registeredSong(), "registration_identity_verification_id", null));
        Map<String, Object> withoutKey = with(registeredSong(), "registration_identity_verification_id", null);
        withoutKey.put("registration_certificate_key", null);
        withoutKey.put("deleted_at", Timestamp.from(NOW));
        withoutKey.put("deleted_reason", "ACCOUNT_WITHDRAWN");
        assertRejectedBy("ck_music_registration_all_or_none", "music", withoutKey);

        Map<String, Object> withdrawn = with(registeredSong(), "registration_identity_verification_id", null);
        withdrawn.put("deleted_at", Timestamp.from(NOW));
        withdrawn.put("deleted_reason", "ACCOUNT_WITHDRAWN");
        insert("music", withdrawn);
    }

    @Test
    void 목록에_없는_삭제_사유는_거절한다() {
        assertRejectedBy("ck_music_deleted_reason", "music", with(deletedSong(), "deleted_reason", "USER_REQUEST"));
    }

    /** 정리 작업이 맡을 곡을 정렬 없이 범위로 읽고 LIMIT에서 멈춘다(ADR music_upload/09 §5, §7). */
    @Test
    void 정리_작업의_대상_조회는_부분_인덱스를_정렬_없이_읽는다() {
        String plan = jdbcTemplate.execute((ConnectionCallback<String>) connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET enable_seqscan = off");
                try (ResultSet rows = statement.executeQuery("""
                        EXPLAIN SELECT id FROM music
                        WHERE deleted_at IS NOT NULL AND objects_purged_at IS NULL
                            AND COALESCE(objects_purge_due_at, deleted_at) <= now()
                        ORDER BY COALESCE(objects_purge_due_at, deleted_at), id
                        LIMIT 100""")) {
                    StringBuilder lines = new StringBuilder();
                    while (rows.next()) {
                        lines.append(rows.getString(1)).append('\n');
                    }
                    return lines.toString();
                }
            } finally {
                try (Statement reset = connection.createStatement()) {
                    reset.execute("RESET enable_seqscan");
                }
            }
        });

        assertThat(plan).contains("idx_music_objects_purge_pending").doesNotContain("Sort");
    }

    @Test
    void 파일_정리_칸은_삭제한_곡에만_쓰고_시도_횟수는_음수가_아니다() {
        assertRejectedBy(
                "ck_music_objects_purge_only_deleted", "music", with(declaredSong(), "objects_purge_attempts", 1));
        assertRejectedBy(
                "ck_music_objects_purge_only_deleted",
                "music",
                with(declaredSong(), "objects_purged_at", Timestamp.from(NOW)));
        assertRejectedBy(
                "ck_music_objects_purge_only_deleted",
                "music",
                with(declaredSong(), "objects_purge_due_at", Timestamp.from(NOW)));
        assertRejectedBy(
                "ck_music_objects_purge_only_deleted", "music", with(declaredSong(), "objects_retain_documents", true));
        assertRejectedBy(
                "ck_music_objects_purge_attempts", "music", with(artistDeletedSong(), "objects_purge_attempts", -1));

        Map<String, Object> purged = artistDeletedSong();
        purged.put("objects_purge_attempts", 3);
        purged.put("objects_purge_due_at", Timestamp.from(NOW));
        purged.put("objects_purged_at", Timestamp.from(NOW));
        purged.put("objects_retain_documents", true);
        insert("music", purged);
    }

    @Test
    void 문서_보존_칸은_삭제하는_순간의_권리_중단_여부만_따른다() {
        Map<String, Object> suspended = with(declaredSong(), "suspended_at", Timestamp.from(NOW));
        Map<String, Object> live = declaredSong();
        insert("music", suspended);
        insert("music", live);

        softDelete(suspended.get("id"));
        softDelete(live.get("id"));
        assertThat(retainsDocuments(suspended.get("id"))).isTrue();
        assertThat(retainsDocuments(live.get("id"))).isFalse();

        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", live.get("id"));
        jdbcTemplate.update("UPDATE music SET suspended_at = NULL WHERE id = ?", suspended.get("id"));
        assertThat(retainsDocuments(suspended.get("id"))).isTrue();
        assertThat(retainsDocuments(live.get("id"))).isFalse();

        jdbcTemplate.update("UPDATE music SET objects_retain_documents = NOT objects_retain_documents");
        assertThat(retainsDocuments(suspended.get("id"))).isTrue();
        assertThat(retainsDocuments(live.get("id"))).isFalse();
    }

    private void softDelete(Object musicId) {
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'ARTIST_DELETED' WHERE id = ?", musicId);
    }

    private boolean retainsDocuments(Object musicId) {
        return jdbcTemplate.queryForObject(
                "SELECT objects_retain_documents FROM music WHERE id = ?", Boolean.class, musicId);
    }

    private Map<String, Object> artistDeletedSong() {
        return with(deletedSong(), "deleted_reason", "ARTIST_DELETED");
    }

    private Map<String, Object> license(Map<String, Object> song) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", uuidV7Generator.generate());
        row.put("music_id", song.get("id"));
        row.put("artist_id", song.get("artist_id"));
        row.put("object_key", "private/rights-evidence/" + UUID.randomUUID());
        row.put("format", "PDF");
        row.put("size_bytes", 1L);
        row.put("sha256", sha256());
        row.put("created_at", Timestamp.from(NOW));
        return row;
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
                "INSERT INTO " + table + " (" + columns + ") VALUES (" + marks + ")",
                row.values().toArray());
    }

    private void assertRejectedBy(String constraintName, String table, Map<String, Object> row) {
        assertThatThrownBy(() -> insert(table, row))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraintName);
    }
}
