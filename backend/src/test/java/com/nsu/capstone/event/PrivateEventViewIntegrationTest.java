package com.nsu.capstone.event;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

@DisplayName("PRIVATE 행사 열람: 조건에 맞는 아티스트만 본다(03 행사 API §4)")
class PrivateEventViewIntegrationTest extends EventIntegrationTestBase {

    /** 본인확인 행은 users를 참조한다. 다음 테스트의 준비가 users를 지울 수 있게 여기서 지운다. */
    @AfterEach
    void deleteIdentityRows() {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    @DisplayName("조건에 맞는 아티스트는 본인확인을 마치기 전에는 404, 마친 뒤에는 200으로 본다")
    void matchingArtistSeesThePrivateEventOnlyAfterIdentityVerification() throws Exception {
        String eventId = registeredId(privateBody());
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        saveMatchingProfile(artist);
        addAvailableSchedule(artist);

        view(artist, eventId).andExpect(status().isNotFound());

        verifyIdentity(artist);

        view(artist, eventId).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(eventId));
    }

    private Map<String, Object> privateBody() {
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        return body;
    }

    private ResultActions view(User viewer, String eventId) throws Exception {
        return mockMvc.perform(get("/api/v1/events/" + eventId).header("Authorization", bearer(viewer)));
    }

    /** {@link #privateBody()}의 행사(11680, BAND, ROCK·POP, 예산 300,000~500,000)에 맞는 프로필. */
    private void saveMatchingProfile(User artist) throws Exception {
        saveProfile(artist, List.of("ROCK"));
    }

    private void saveProfile(User artist, List<String> genres) throws Exception {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("name", "밴드");
        profile.put("bio", null);
        profile.put("artistTypes", List.of("BAND"));
        profile.put("genres", genres);
        profile.put("regionCodes", List.of("11"));
        profile.put("feeMin", 300000);
        profile.put("feeMax", 800000);
        mockMvc.perform(put("/api/v1/me/artist-profile")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(profile)))
                .andExpect(status().isOk());
    }

    /** 행사 시간(2026-11-06 18:00~19:00)을 덮는 AVAILABLE 일정. */
    private void addAvailableSchedule(User artist) {
        jdbcTemplate.update(
                "INSERT INTO artist_schedules (id, user_id, start_at, end_at, status, title) "
                        + "VALUES (?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), 'AVAILABLE', NULL)",
                uuidV7Generator.generate(),
                artist.getId(),
                "2026-11-06 17:00:00+09",
                "2026-11-06 20:00:00+09");
    }

    private void verifyIdentity(User artist) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update(
                "INSERT INTO identity_verification_attempts "
                        + "(id, user_id, status, rejection_reason, created_at, expires_at, closed_at) "
                        + "VALUES (?, ?, 'VERIFIED', NULL, now(), now() + interval '15 minutes', now())",
                attemptId,
                artist.getId());
        jdbcTemplate.update(
                "INSERT INTO identity_verifications "
                        + "(id, user_id, attempt_id, source, mock_name_ciphertext, verified_at) "
                        + "VALUES (?, ?, ?, 'SANDBOX', NULL, now())",
                uuidV7Generator.generate(),
                artist.getId(),
                attemptId);
    }
}
