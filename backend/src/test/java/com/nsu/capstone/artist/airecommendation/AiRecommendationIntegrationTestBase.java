package com.nsu.capstone.artist.airecommendation;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

    /** 지금 버전이 아닌 문구로 켜 둔 상태. API로는 만들 수 없어 행을 직접 넣는다. */
    void insertOpenConsent(User user, String version, Instant consentedAt) {
        jdbcTemplate.update(
                "INSERT INTO ai_analysis_consents (id, artist_id, consent_version, consented_at) VALUES (?, ?, ?, ?)",
                uuidV7Generator.generate(),
                user.getId(),
                version,
                OffsetDateTime.ofInstant(consentedAt, ZoneOffset.UTC));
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
