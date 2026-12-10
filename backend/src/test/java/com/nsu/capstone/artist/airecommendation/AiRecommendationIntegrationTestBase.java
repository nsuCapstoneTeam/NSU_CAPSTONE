package com.nsu.capstone.artist.airecommendation;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.ResultActions;

abstract class AiRecommendationIntegrationTestBase extends EventIntegrationTestBase {

    static final String PATH = "/api/v1/me/ai-recommendation";

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 동의와 revision이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteAiRecommendationRows() {
        jdbcTemplate.update("DELETE FROM ai_analysis_consents");
        jdbcTemplate.update("DELETE FROM ai_recommendation_revisions");
    }

    ResultActions getSetting(User caller) throws Exception {
        return mockMvc.perform(get(PATH).header("Authorization", bearer(caller)));
    }

    ResultActions turnOn(User caller, String consentVersion, long revision) throws Exception {
        return putRaw(caller, "{\"consentVersion\": \"%s\", \"revision\": %d}".formatted(consentVersion, revision));
    }

    ResultActions putRaw(User caller, String json) throws Exception {
        return mockMvc.perform(put(PATH)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json));
    }

    ResultActions turnOff(User caller) throws Exception {
        return mockMvc.perform(delete(PATH).header("Authorization", bearer(caller)));
    }

    /** API를 거치지 않고 열린 동의 행을 넣는다. 지금 버전이 아닌 문구처럼 API로 만들 수 없는 상태에도 쓴다. */
    void insertOpenConsent(User user, String version, Instant consentedAt) {
        jdbcTemplate.update(
                "INSERT INTO ai_analysis_consents (id, artist_id, consent_version, consented_at) VALUES (?, ?, ?, ?)",
                uuidV7Generator.generate(),
                user.getId(),
                version,
                OffsetDateTime.ofInstant(consentedAt, ZoneOffset.UTC));
    }

    /** 음원이 아직 처리 중인 곡 하나. DEMO_SEED는 신고·동의 칸을 비운다(ADR music_upload/04 §9). */
    UUID insertSong(User owner, RightsBasis basis) {
        UUID musicId = uuidV7Generator.generate();
        boolean declared = basis != RightsBasis.DEMO_SEED;
        jdbcTemplate.update(
                """
                INSERT INTO music
                    (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                     is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                     upload_sha256, audio_revision, created_at)
                VALUES (?, ?, '곡', ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN now() END,
                        sha256(convert_to(CAST(? AS text), 'UTF8')), 1, now())
                """,
                musicId,
                owner.getId(),
                declared ? false : null,
                declared ? true : null,
                declared ? false : null,
                declared ? false : null,
                basis.name(),
                declared ? "v1" : null,
                declared,
                musicId);
        jdbcTemplate.update("""
                INSERT INTO music_audio_revisions
                    (music_id, artist_id, audio_revision, object_key, audio_format, size_bytes, sha256,
                     duration_micros, processing_status, created_at)
                SELECT id, artist_id, 1, 'private/ai-samples/' || gen_random_uuid(), 'MP3', 1, upload_sha256, 1,
                       'PROCESSING', now()
                FROM music WHERE id = ?
                """, musicId);
        return musicId;
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    long revisionRows(User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM ai_recommendation_revisions WHERE artist_id = ?", Long.class, user.getId());
    }

    long consentRows(User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM ai_analysis_consents WHERE artist_id = ?", Long.class, user.getId());
    }
}
