package com.nsu.capstone.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/** 관리자 아티스트 조회 API(계약 12). */
class AdminArtistApiIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/{artistId}";

    private AdminTestKey key;
    private User artist;

    @BeforeEach
    void keyAndArtist() throws Exception {
        key = issueKeyTo("octocat");
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    @Test
    void 확인_기록과_연결이_없는_아티스트의_요약은_빈_목록이고_ID는_소문자다() throws Exception {
        UUID id = artist.getId();

        adminGet(SUMMARY, id.toString().toUpperCase(Locale.ROOT))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                                {"artistId":"%s","accountStatus":"ACTIVE","evidence":[],"externalAccounts":[]}""".formatted(id), JsonCompareMode.STRICT));
    }

    @Test
    void 없는_ID와_EVENT_PARTNER의_ID는_ARTIST_NOT_FOUND다() throws Exception {
        for (UUID id : List.of(uuidV7Generator.generate(), partner.getId())) {
            adminGet(SUMMARY, id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"));
        }
    }

    @Test
    void 증빙은_확인_항목_순서이고_시각은_서울_초_단위다() throws Exception {
        insertEvidence(artist, "OFFICIAL_ACTIVITY", "2026-11-25T05:03:00.123456Z");
        insertEvidence(artist, "BUSINESS_REGISTRATION", "2026-11-20T01:00:05Z");
        insertEvidence(
                newUser(UserRole.ARTIST, "other@example.com"), "PERFORMANCE_PARTICIPATION", "2026-11-21T01:00:00Z");

        adminGet(SUMMARY, artist.getId())
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"artistId":"%s","accountStatus":"ACTIVE","externalAccounts":[],"evidence":[
                          {"verificationType":"BUSINESS_REGISTRATION","verifiedAt":"2026-11-20T10:00:05+09:00"},
                          {"verificationType":"OFFICIAL_ACTIVITY","verifiedAt":"2026-11-25T14:03:00+09:00"}]}
                        """.formatted(artist.getId()), JsonCompareMode.STRICT));
    }

    @Test
    void 외부_계정은_플랫폼_순서이고_마지막_확인_시각을_준다() throws Exception {
        insertAccount("SPOTIFY", "4Z8W4fKeB5YxbusRsdQVPb", "2026-11-21T01:00:00Z", "2026-11-21T01:00:00Z");
        insertAccount("YOUTUBE", "UCx5XG1OV2P6uZZ5FSM9Ttw0", "2026-11-20T01:00:00Z", "2026-11-26T18:00:00Z");

        adminGet(SUMMARY, artist.getId())
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"artistId":"%s","accountStatus":"ACTIVE","evidence":[],"externalAccounts":[
                          {"platform":"YOUTUBE","connectedAt":"2026-11-20T10:00:00+09:00",
                           "lastConfirmedAt":"2026-11-27T03:00:00+09:00"},
                          {"platform":"SPOTIFY","connectedAt":"2026-11-21T10:00:00+09:00",
                           "lastConfirmedAt":"2026-11-21T10:00:00+09:00"}]}
                        """.formatted(artist.getId()), JsonCompareMode.STRICT));
    }

    private void insertAccount(String provider, String providerAccountId, String connectedAt, String refreshedAt) {
        jdbcTemplate.update(
                "INSERT INTO external_accounts (id, artist_id, provider, provider_account_id, connected_at,"
                        + " refreshed_at) VALUES (?, ?, ?, ?, ?::timestamptz, ?::timestamptz)",
                uuidV7Generator.generate(),
                artist.getId(),
                provider,
                providerAccountId,
                connectedAt,
                refreshedAt);
    }

    private void insertEvidence(User owner, String type, String verifiedAt) {
        jdbcTemplate.update(
                "INSERT INTO evidence_verifications (id, artist_id, verification_type, verified_at)"
                        + " VALUES (?, ?, ?, ?::timestamptz)",
                uuidV7Generator.generate(),
                owner.getId(),
                type,
                verifiedAt);
    }

    private ResultActions adminGet(String path, Object... variables) throws Exception {
        return mockMvc.perform(get(path, variables).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()));
    }
}
