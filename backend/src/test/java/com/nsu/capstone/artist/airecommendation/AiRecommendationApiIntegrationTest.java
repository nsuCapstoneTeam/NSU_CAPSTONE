package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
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
        turnOn(artist, "v1", 0).andExpect(status().isOk());
        clock.set(NOW.plusSeconds(60));

        turnOn(artist, "v1", 0).andExpect(status().isOk()).andExpect(content().json("""
                {"consent": {"version": "v1", "consentedAt": "2026-10-18T10:00:00+09:00"}, "revision": 1}
                """));

        assertThat(consentRows(artist)).isEqualTo(1);
    }

    /** 켜기 커밋 → 응답 유실 → 다른 탭의 끄기 → 첫 켜기 재전송 */
    @Test
    void aTurnOnResentAfterATurnOffDoesNotBringTheConsentBack() throws Exception {
        turnOn(artist, "v1", 0).andExpect(status().isOk());
        turnOff(artist).andExpect(status().isNoContent());

        turnOn(artist, "v1", 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_RECOMMENDATION_STATE_CHANGED"));

        getSetting(artist).andExpect(content().json("""
                {"isTurnedOn": false, "revision": 2}
                """));
        assertThat(consentRows(artist)).isEqualTo(1);
    }

    @Test
    void agreeingToTheCurrentVersionClosesTheOlderConsentAsSuperseded() throws Exception {
        insertOpenConsent(artist, "v0", NOW.minusSeconds(60));

        turnOn(artist, "v1", 0).andExpect(status().isOk()).andExpect(content().json("""
                {"consent": {"version": "v1"}, "revision": 1}
                """));

        assertThat(jdbcTemplate.queryForList(
                        "SELECT consent_version, end_reason FROM ai_analysis_consents WHERE artist_id = ? ORDER BY seq",
                        artist.getId()))
                .extracting(row -> row.get("consent_version"), row -> row.get("end_reason"))
                .containsExactly(tuple("v0", "SUPERSEDED"), tuple("v1", null));
    }

    @Test
    void refusesAVersionThatIsNotTheCurrentWording() throws Exception {
        turnOn(artist, "v0", 0)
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

    /** 탈퇴가 먼저 커밋되면 끄기는 아무것도 남기지 않는다. 탈퇴가 지운 revision 행이 되살아나면 안 된다. */
    @Test
    void turningOffAWithdrawnAccountWritesNothing() throws Exception {
        changeStatus(artist, "WITHDRAWN");

        turnOff(artist).andExpect(status().isNoContent());

        assertThat(revisionRows(artist)).isZero();
    }

    @Test
    void turningOffClosesTheConsentAsWithdrawnAndKeepsTheRow() throws Exception {
        turnOn(artist, "v1", 0).andExpect(status().isOk());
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
    void turningOnRecordsTheShownVersionAndTheConsentTime() throws Exception {
        clock.set(Instant.parse("2026-12-10T01:02:03.456789Z"));
        String on = """
                {"isTurnedOn": true, "consent": {"version": "v1", "consentedAt": "2026-12-10T10:02:03+09:00"},
                 "isRecommendationEnabled": false, "notRecommendableReasons": ["NO_RECOMMENDABLE_MUSIC"],
                 "revision": 1}
                """;

        turnOn(artist, "v1", 0).andExpect(status().isOk()).andExpect(content().json(on, JsonCompareMode.STRICT));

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
