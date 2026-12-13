package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.json.JsonCompareMode;

class AiRecommendationApiIntegrationTest extends AiRecommendationIntegrationTestBase {

    @Test
    void resendingTheSameVersionKeepsTheFirstConsentEvenWithAnOldRevision() throws Exception {
        turnOn(artist, "v2", 0).andExpect(status().isOk());
        clock.set(NOW.plusSeconds(60));

        turnOn(artist, "v2", 0).andExpect(status().isOk()).andExpect(content().json("""
                {"consent": {"version": "v2", "consentedAt": "2026-10-18T10:00:00+09:00"}, "revision": 1}
                """));

        assertThat(consentRows(artist)).isEqualTo(1);
    }

    /** 켜기 커밋 → 응답 유실 → 다른 탭의 끄기 → 첫 켜기 재전송 */
    @Test
    void aTurnOnResentAfterATurnOffDoesNotBringTheConsentBack() throws Exception {
        turnOn(artist, "v2", 0).andExpect(status().isOk());
        turnOff(artist).andExpect(status().isNoContent());

        turnOn(artist, "v2", 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_RECOMMENDATION_STATE_CHANGED"));

        getSetting(artist).andExpect(content().json("""
                {"isTurnedOn": false, "revision": 2}
                """));
        assertThat(consentRows(artist)).isEqualTo(1);
    }

    @Test
    void agreeingToTheCurrentVersionClosesTheOlderConsentAsSuperseded() throws Exception {
        insertOpenConsent(artist, "v1", NOW.minusSeconds(60));

        turnOn(artist, "v2", 0).andExpect(status().isOk()).andExpect(content().json("""
                {"consent": {"version": "v2"}, "revision": 1}
                """));

        assertThat(jdbcTemplate.queryForList(
                        "SELECT consent_version, end_reason FROM ai_analysis_consents WHERE artist_id = ? ORDER BY seq",
                        artist.getId()))
                .extracting(row -> row.get("consent_version"), row -> row.get("end_reason"))
                .containsExactly(tuple("v1", "SUPERSEDED"), tuple("v2", null));
    }

    @Test
    void refusesAVersionThatIsNotTheCurrentWording() throws Exception {
        turnOn(artist, "v0", 0)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUIRED_TERMS_NOT_AGREED"));

        assertThat(consentRows(artist)).isZero();
    }

    /** 문구가 v2로 올라간 뒤 옛 문구(v1)를 보여 준 화면의 켜기 요청은 받지 않는다(ADR ai_recommendation_optin/00 결정 8). */
    @Test
    void refusesThePreviousVersionOnceTheWordingHasMoved() throws Exception {
        turnOn(artist, "v1", 0)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUIRED_TERMS_NOT_AGREED"));

        assertThat(consentRows(artist)).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"revision\": 0}",
                "{\"consentVersion\": null, \"revision\": 0}",
                "{\"consentVersion\": \"\", \"revision\": 0}",
                "{\"consentVersion\": \"  \", \"revision\": 0}",
                "{\"consentVersion\": \"vvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvv\", \"revision\": 0}",
                "{\"consentVersion\": \"v1\"}",
                "{\"consentVersion\": \"v1\", \"revision\": null}",
                "{\"consentVersion\": \"v1\", \"revision\": -1}"
            })
    void refusesABodyThatBreaksTheFieldRules(String body) throws Exception {
        putRaw(artist, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(consentRows(artist)).isZero();
    }

    /** 역할은 본문을 읽기 전에 거른다. 깨진 JSON을 보낸 EVENT_PARTNER도 403이다(API 13 §4 검사 순서). */
    @Test
    void refusesAnEventPartnerBeforeReadingTheBody() throws Exception {
        putRaw(partner, "{")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        getSetting(partner).andExpect(status().isForbidden());
        turnOff(partner).andExpect(status().isForbidden());
    }

    /** 탈퇴가 커밋된 뒤의 끄기는 인증에서 거절된다. 탈퇴가 지운 revision 행이 되살아나면 안 된다. */
    @Test
    void turningOffAWithdrawnAccountWritesNothing() throws Exception {
        changeStatus(artist, "WITHDRAWN");

        turnOff(artist).andExpect(status().isUnauthorized());

        assertThat(revisionRows(artist)).isZero();
    }

    @Test
    void turningOffClosesTheConsentAsWithdrawnAndKeepsTheRow() throws Exception {
        turnOn(artist, "v2", 0).andExpect(status().isOk());
        clock.set(NOW.plusSeconds(60));

        turnOff(artist).andExpect(status().isNoContent());

        getSetting(artist).andExpect(content().json("""
                {"isTurnedOn": false, "consent": null, "isRecommendationEnabled": false,
                 "notRecommendableReasons": ["NOT_TURNED_ON", "NO_RECOMMENDABLE_MUSIC"], "revision": 2}
                """, JsonCompareMode.STRICT));
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT ended_at = ? AS ended_now, end_reason FROM ai_analysis_consents WHERE artist_id = ?",
                        OffsetDateTime.ofInstant(NOW.plusSeconds(60), ZoneOffset.UTC),
                        artist.getId()))
                .containsEntry("ended_now", true)
                .containsEntry("end_reason", "WITHDRAWN");
    }

    @Test
    void turningOffWhenAlreadyOffOnlyRaisesTheRevision() throws Exception {
        turnOff(artist).andExpect(status().isNoContent());
        turnOff(artist).andExpect(status().isNoContent());

        getSetting(artist).andExpect(content().json("""
                {"isTurnedOn": false, "revision": 2}
                """));
        assertThat(consentRows(artist)).isZero();
    }

    /** NSU-206이 쓸 끈 시각은 가장 최근 기간(seq 최대)의 ended_at이다. 서버 시계가 어긋나면 max(ended_at)과 다르다. */
    @Test
    void eachPeriodIsKeptAndTheLatestOneTellsWhenItWasTurnedOff() throws Exception {
        turnOn(artist, "v2", 0).andExpect(status().isOk());
        clock.set(NOW.plusSeconds(600));
        turnOff(artist).andExpect(status().isNoContent());
        clock.set(NOW.plusSeconds(60));
        turnOn(artist, "v2", 2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(3));
        clock.set(NOW.plusSeconds(120));
        turnOff(artist).andExpect(status().isNoContent());

        assertThat(consentRows(artist)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT ended_at FROM ai_analysis_consents WHERE artist_id = ? ORDER BY seq DESC LIMIT 1",
                        OffsetDateTime.class,
                        artist.getId()))
                .isEqualTo(OffsetDateTime.ofInstant(NOW.plusSeconds(120), ZoneOffset.UTC));
    }

    /** 계정 상태 거절은 본문 검사보다 앞이다. 끄기는 철회라서 정지 계정도 할 수 있다(API 13 §4). */
    @Test
    void aSuspendedArtistCannotTurnItOnButCanTurnItOff() throws Exception {
        turnOn(artist, "v2", 0).andExpect(status().isOk());
        changeStatus(artist, "SUSPENDED");

        putRaw(artist, "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        turnOff(artist).andExpect(status().isNoContent());

        getSetting(artist).andExpect(content().json("""
                {"isTurnedOn": false, "consent": null, "revision": 2,
                 "notRecommendableReasons": ["NOT_TURNED_ON", "ACCOUNT_NOT_ACTIVE", "NO_RECOMMENDABLE_MUSIC"]}
                """));
    }

    @Test
    void refusesARequestWithoutAToken() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(PATH).contentType(APPLICATION_JSON).content("{")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    /** 문법이 틀렸거나 필드 타입으로 바꿀 수 없는 본문은 code 없는 ProblemDetail이다(API 13 §4). */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "{",
                "{\"consentVersion\": \"v1\", \"revision\": \"abc\"}",
                "{\"consentVersion\": \"v1\", \"revision\": {}}",
                "{\"consentVersion\": \"v1\", \"revision\": -0.5}",
                "{\"consentVersion\": \"v1\", \"revision\": 0.5}",
                "{\"consentVersion\": \"v1\", \"revision\": 1.0}",
                "{\"consentVersion\": {}, \"revision\": 0}"
            })
    void refusesAMalformedBodyAsAProblemDetail(String body) throws Exception {
        putRaw(artist, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());

        assertThat(consentRows(artist)).isZero();
    }

    @Test
    void turningOnRecordsTheShownVersionAndTheConsentTime() throws Exception {
        clock.set(Instant.parse("2026-12-10T01:02:03.456789Z"));
        String on = """
                {"isTurnedOn": true, "consent": {"version": "v2", "consentedAt": "2026-12-10T10:02:03+09:00"},
                 "isRecommendationEnabled": false, "notRecommendableReasons": ["NO_RECOMMENDABLE_MUSIC"],
                 "revision": 1}
                """;

        turnOn(artist, "v2", 0).andExpect(status().isOk()).andExpect(content().json(on, JsonCompareMode.STRICT));

        getSetting(artist).andExpect(content().json(on, JsonCompareMode.STRICT));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT consented_at FROM ai_analysis_consents WHERE artist_id = ?",
                        OffsetDateTime.class,
                        artist.getId()))
                .isEqualTo(OffsetDateTime.parse("2026-12-10T01:02:03.456789Z"));
    }

    @Test
    void showsTheOffStateToAnArtistWhoNeverTurnedItOn() throws Exception {
        getSetting(artist).andExpect(status().isOk()).andExpect(content().json("""
                {"isTurnedOn": false, "consent": null, "isRecommendationEnabled": false,
                 "notRecommendableReasons": ["NOT_TURNED_ON", "NO_RECOMMENDABLE_MUSIC"], "revision": 0}
                """, JsonCompareMode.STRICT));
    }
}
