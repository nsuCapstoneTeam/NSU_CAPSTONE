package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MvcResult;

/** 관리자 API 접속기록(계약 12 §1.5, ADR admin_system/00 8번). */
class AdminAccessRecordIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/{artistId}";

    private AdminTestKey key;
    private User artist;

    @BeforeEach
    void keyAndArtist() throws Exception {
        key = issueKeyTo("octocat");
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    @Test
    void 조회_한_번에_접속기록_한_행이_남는다() throws Exception {
        MvcResult result = mockMvc.perform(
                        get(SUMMARY, artist.getId()).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isOk())
                .andReturn();

        UUID keyId = jdbcTemplate.queryForObject("SELECT id FROM admin_api_keys", UUID.class);
        assertThat(records())
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("operator_login", "octocat")
                        .containsEntry("api_key_id", keyId)
                        .containsEntry(
                                "request_id",
                                UUID.fromString(result.getResponse().getHeader("X-Request-Id")))
                        .containsEntry("route", "GET /api/admin/v1/artists/{artistId}")
                        .containsEntry("subject_user_id", artist.getId()));
        assertThat(jdbcTemplate
                        .queryForObject("SELECT occurred_at FROM admin_access_records", OffsetDateTime.class)
                        .toInstant())
                .isEqualTo(clock.instant());
    }

    private List<Map<String, Object>> records() {
        return jdbcTemplate.queryForList(
                "SELECT operator_login, api_key_id, request_id, route, subject_user_id FROM admin_access_records");
    }
}
