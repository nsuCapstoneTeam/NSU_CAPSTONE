package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.ResultActions;

/** 관리자 아티스트 조회 API(계약 12). */
class AdminArtistApiIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/{artistId}";
    private static final String EVIDENCE_EVENTS = SUMMARY + "/evidence-events";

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

    /** 공개 조회와 달리 SUSPENDED·WITHDRAWN을 404로 숨기지 않는다(계약 12 §2). */
    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "SUSPENDED", "WITHDRAWN"})
    void 계정_상태와_상관없이_조회하고_accountStatus를_준다(String accountStatus) throws Exception {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", accountStatus, artist.getId());

        for (String path : List.of(SUMMARY, EVIDENCE_EVENTS, SUMMARY + "/external-account-events")) {
            adminGet(path, artist.getId()).andExpect(status().isOk());
        }
        adminGet(SUMMARY, artist.getId()).andExpect(jsonPath("$.accountStatus").value(accountStatus));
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

    @Test
    void 증빙_이력은_최근_사건부터이고_같은_시각이면_eventId_역순이다() throws Exception {
        UUID first = UUID.fromString("0193a1b2-0000-7000-8000-000000000001");
        UUID revoke = UUID.fromString("0193a1b2-0000-7000-8000-000000000002");
        UUID sameTime = UUID.fromString("0193a1b2-0000-7000-8000-000000000003");
        UUID official = UUID.fromString("0193a1b2-0000-7000-8000-0000000000a1");
        UUID business = UUID.fromString("0193a1b2-0000-7000-8000-0000000000a2");
        insertEvidenceEvent(first, artist, official, "OFFICIAL_ACTIVITY", "GRANTED", null, "2026-11-25T05:03:00Z");
        insertEvidenceEvent(
                revoke, artist, official, "OFFICIAL_ACTIVITY", "REVOKED", "FACT_CHANGED", "2026-11-28T00:10:00Z");
        insertEvidenceEvent(
                sameTime, artist, business, "BUSINESS_REGISTRATION", "GRANTED", null, "2026-11-25T05:03:00Z");
        insertEvidenceEvent(
                uuidV7Generator.generate(),
                newUser(UserRole.ARTIST, "other@example.com"),
                uuidV7Generator.generate(),
                "OFFICIAL_ACTIVITY",
                "GRANTED",
                null,
                "2026-11-29T00:00:00Z");

        adminGet(EVIDENCE_EVENTS, artist.getId())
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("""
                        {"page":0,"size":20,"totalElements":3,"totalPages":1,"items":[
                          {"eventId":"%2$s","evidenceVerificationId":"%4$s","verificationType":"OFFICIAL_ACTIVITY",
                           "eventType":"REVOKED","operator":"octocat","reason":"FACT_CHANGED",
                           "occurredAt":"2026-11-28T09:10:00+09:00"},
                          {"eventId":"%3$s","evidenceVerificationId":"%5$s","verificationType":"BUSINESS_REGISTRATION",
                           "eventType":"GRANTED","operator":"octocat","reason":null,
                           "occurredAt":"2026-11-25T14:03:00+09:00"},
                          {"eventId":"%1$s","evidenceVerificationId":"%4$s","verificationType":"OFFICIAL_ACTIVITY",
                           "eventType":"GRANTED","operator":"octocat","reason":null,
                           "occurredAt":"2026-11-25T14:03:00+09:00"}]}
                        """.formatted(first, revoke, sameTime, official, business), JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=abc", "page=abc", "page=-1", "size=0", "size=101", "page=99999999999"})
    void 범위를_벗어난_page와_size는_VALIDATION_ERROR다(String query) throws Exception {
        String[] parameter = query.split("=");

        mockMvc.perform(get(EVIDENCE_EVENTS, artist.getId())
                        .queryParam(parameter[0], parameter[1])
                        .with(adminPort())
                        .header(HttpHeaders.AUTHORIZATION, key.bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 검사_순서는_아티스트_ID_다음_page와_size_다음_대상이다() throws Exception {
        adminGet(EVIDENCE_EVENTS + "?size=0", "1-2-3-4-5")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARTIST_ID"));
        adminGet(EVIDENCE_EVENTS + "?size=0", uuidV7Generator.generate())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        adminGet(EVIDENCE_EVENTS + "?size=100", uuidV7Generator.generate())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ARTIST_NOT_FOUND"));
    }

    /** 응답은 계약 12 §3·§4의 필드만 낸다. 연락처, 실명 확인 기록, 플랫폼 계정 ID는 어느 응답에도 없다(SEC-120). */
    @Test
    void 세_응답에_이메일_전화번호_실명_플랫폼_계정_ID가_없다() throws Exception {
        String channel = "UCx5XG1OV2P6uZZ5FSM9Ttw0";
        insertAccount("YOUTUBE", channel, "2026-11-20T01:00:00Z", "2026-11-20T01:00:00Z");
        insertEvidence(artist, "BUSINESS_REGISTRATION", "2026-11-20T01:00:00Z");
        insertEvidenceEvent(
                eventId(1), artist, eventId(2), "BUSINESS_REGISTRATION", "GRANTED", null, "2026-11-20T01:00:00Z");
        insertAccountEvent(eventId(3), artist, eventId(4), "CONNECTED", "ARTIST", null, "2026-11-20T01:00:00Z");
        insertMockIdentity("홍길동");

        for (String path : List.of(SUMMARY, EVIDENCE_EVENTS, SUMMARY + "/external-account-events")) {
            String body = adminGet(path, artist.getId())
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);

            assertThat(body)
                    .doesNotContain(artist.getEmail(), "01011112222", "홍길동", channel)
                    .doesNotContainIgnoringCase("email", "phone", "password", "identity", "providerAccountId");
        }
    }

    /** 실명 확인 행은 users를 참조한다. 다음 테스트의 users 삭제 전에 지운다. */
    @AfterEach
    void deleteIdentityRows() {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    private void insertMockIdentity(String name) {
        UUID attempt = uuidV7Generator.generate();
        jdbcTemplate.update(
                "INSERT INTO identity_verification_attempts (id, user_id, status, created_at, expires_at, closed_at)"
                        + " VALUES (?, ?, 'VERIFIED', now(), now() + interval '1 hour', now())",
                attempt,
                artist.getId());
        jdbcTemplate.update(
                "INSERT INTO identity_verifications (id, user_id, attempt_id, source, mock_name_ciphertext,"
                        + " verified_at) VALUES (?, ?, ?, 'MOCK', ?, now())",
                uuidV7Generator.generate(),
                artist.getId(),
                attempt,
                name.getBytes(StandardCharsets.UTF_8));
    }

    private void insertEvidenceEvent(
            UUID eventId, User owner, UUID recordId, String type, String eventType, String reason, String occurredAt) {
        jdbcTemplate.update(
                "INSERT INTO evidence_verification_audit_events (id, artist_id, evidence_verification_id,"
                        + " verification_type, event_type, operator, reason, occurred_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'octocat', ?, ?::timestamptz)",
                eventId,
                owner.getId(),
                recordId,
                type,
                eventType,
                reason,
                occurredAt);
    }

    @Test
    void 외부_계정_이력은_행위자와_사유를_주고_운영자_필드가_없다() throws Exception {
        UUID connect = UUID.fromString("0193a1b2-0000-7000-8000-000000000011");
        UUID takedown = UUID.fromString("0193a1b2-0000-7000-8000-000000000012");
        UUID account = UUID.fromString("0193a1b2-0000-7000-8000-0000000000b1");
        insertAccountEvent(connect, artist, account, "CONNECTED", "ARTIST", null, "2026-11-20T01:00:00Z");
        insertAccountEvent(
                takedown, artist, account, "DISCONNECTED", "OPERATOR", "TAKEDOWN_RIGHTS", "2026-11-29T02:00:00Z");

        adminGet(SUMMARY + "/external-account-events", artist.getId())
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"page":0,"size":20,"totalElements":2,"totalPages":1,"items":[
                          {"eventId":"%2$s","externalAccountId":"%3$s","platform":"YOUTUBE",
                           "eventType":"DISCONNECTED","actor":"OPERATOR","reason":"TAKEDOWN_RIGHTS",
                           "occurredAt":"2026-11-29T11:00:00+09:00"},
                          {"eventId":"%1$s","externalAccountId":"%3$s","platform":"YOUTUBE",
                           "eventType":"CONNECTED","actor":"ARTIST","reason":null,
                           "occurredAt":"2026-11-20T10:00:00+09:00"}]}
                        """.formatted(connect, takedown, account), JsonCompareMode.STRICT));
    }

    @Test
    void 이력은_page와_size로_나뉘고_범위를_넘은_page는_빈_목록이다() throws Exception {
        User other = newUser(UserRole.ARTIST, "other@example.com");
        UUID account = uuidV7Generator.generate();
        for (int number = 1; number <= 25; number++) {
            insertAccountEvent(eventId(number), artist, account, "CONNECTED", "ARTIST", null, "2026-11-20T01:00:00Z");
        }
        insertAccountEvent(eventId(99), other, account, "CONNECTED", "ARTIST", null, "2026-11-20T01:00:00Z");
        String path = SUMMARY + "/external-account-events";

        adminGet(path, artist.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.items[0].eventId").value(eventId(25).toString()))
                .andExpect(jsonPath("$.items[19].eventId").value(eventId(6).toString()))
                .andExpect(jsonPath("$.totalElements").value(25))
                .andExpect(jsonPath("$.totalPages").value(2));
        adminGet(path + "?page=1", artist.getId())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[4].eventId").value(eventId(1).toString()));
        adminGet(path + "?page=2147483647&size=100", artist.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(25))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void 사건이_없는_이력은_빈_페이지이고_요약은_page와_size를_보지_않는다() throws Exception {
        adminGet(EVIDENCE_EVENTS, artist.getId())
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[],"page":0,"size":20,"totalElements":0,"totalPages":0}""", JsonCompareMode.STRICT));
        adminGet(SUMMARY + "?page=-1&size=abc", artist.getId()).andExpect(status().isOk());
    }

    private static UUID eventId(int number) {
        return UUID.fromString("0193a1b2-0000-7000-8000-%012d".formatted(number));
    }

    private void insertAccountEvent(
            UUID eventId,
            User owner,
            UUID accountId,
            String eventType,
            String actor,
            String reason,
            String occurredAt) {
        jdbcTemplate.update(
                "INSERT INTO external_account_audit_events (id, artist_id, external_account_id, provider,"
                        + " event_type, actor, reason, occurred_at)"
                        + " VALUES (?, ?, ?, 'YOUTUBE', ?, ?, ?, ?::timestamptz)",
                eventId,
                owner.getId(),
                accountId,
                eventType,
                actor,
                reason,
                occurredAt);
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
