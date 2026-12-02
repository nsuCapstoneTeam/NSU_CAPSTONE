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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** V19 곡 테이블의 DB 제약(ADR music_upload/04 §4) */
class MusicSchemaIntegrationTest extends EventIntegrationTestBase {

    private final SecureRandom random = new SecureRandom();

    private User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "music-schema-artist@example.com");
    }

    /** 곡 테이블이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteMusicRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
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
