package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** AI 등록 시도 표의 DB 제약(ADR music_upload/06 §4) */
class AudioRegistrationSchemaIntegrationTest extends EventIntegrationTestBase {

    private UUID musicId;

    @BeforeEach
    void createSong() {
        UUID artistId =
                newUser(UserRole.ARTIST, "registration-schema@example.com").getId();
        musicId = RegistrationFixtures.processingSong(jdbcTemplate, artistId);
    }

    @Test
    void 시도_횟수_점유_짝_profile_길이_통지_조건이_틀린_행을_거절한다() {
        assertRejectedBy("ck_music_audio_registrations_attempts", with("attempts", -1));
        assertRejectedBy("ck_music_audio_registrations_lease", with("lease_token", UUID.randomUUID()));
        assertRejectedBy("ck_music_audio_registrations_profile", with("generation_profile_sha256", new byte[31]));
        assertRejectedBy(
                "ck_music_audio_registrations_notified", with("active_notified_at", java.sql.Timestamp.from(NOW)));

        Map<String, Object> valid = with("generation_profile_sha256", new byte[32]);
        valid.put("active_notified_at", java.sql.Timestamp.from(NOW));
        insert(valid);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music_audio_registrations", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void 판정은_목록_안의_값이고_reason은_판정이_있을_때만_패턴을_지킨_값이다() {
        assertRejectedBy("ck_music_audio_registrations_verdict", with("ai_verdict", "TIMEOUT"));
        assertRejectedBy("ck_music_audio_registrations_verdict_reason", with("ai_verdict_reason", "too_long"));
        Map<String, Object> badReason = with("ai_verdict", "INPUT_REJECTED");
        badReason.put("ai_verdict_reason", "Not A Reason");
        assertRejectedBy("ck_music_audio_registrations_verdict_reason", badReason);

        insert(with("ai_verdict", "SOURCE_CONFLICT"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music_audio_registrations", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void revision_행을_지우면_시도_행도_지워진다() {
        insert(row());

        jdbcTemplate.update("DELETE FROM music_audio_revisions WHERE music_id = ?", musicId);

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music_audio_registrations", Integer.class))
                .isZero();
    }

    private Map<String, Object> row() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("music_id", musicId);
        row.put("audio_revision", 1L);
        row.put("attempts", 0);
        row.put("next_attempt_at", java.sql.Timestamp.from(NOW));
        row.put("created_at", java.sql.Timestamp.from(NOW));
        row.put("updated_at", java.sql.Timestamp.from(NOW));
        return row;
    }

    private Map<String, Object> with(String column, Object value) {
        Map<String, Object> row = row();
        row.put(column, value);
        return row;
    }

    private void insert(Map<String, Object> row) {
        jdbcTemplate.update(
                "INSERT INTO music_audio_registrations (" + String.join(", ", row.keySet()) + ") VALUES ("
                        + "?, ".repeat(row.size() - 1) + "?)",
                row.values().toArray());
    }

    private void assertRejectedBy(String constraint, Map<String, Object> row) {
        assertThatThrownBy(() -> insert(row))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
