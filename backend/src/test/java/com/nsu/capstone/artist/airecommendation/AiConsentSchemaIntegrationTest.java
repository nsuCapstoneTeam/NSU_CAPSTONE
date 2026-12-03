package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

/** API 13 §5의 표 불변식은 DB가 지킨다. 운영자의 직접 SQL도 어기지 못한다. */
class AiConsentSchemaIntegrationTest extends AiRecommendationIntegrationTestBase {

    private static final String CHECK_VIOLATION = "23514";

    @Test
    void onlyAnActiveArtistCanGetANewConsentRow() {
        assertRejectedAsCheckViolation(() -> insertOpenConsent(partner, "v1", NOW));
        changeStatus(artist, "SUSPENDED");
        assertRejectedAsCheckViolation(() -> insertOpenConsent(artist, "v1", NOW));
        changeStatus(artist, "WITHDRAWN");
        assertRejectedAsCheckViolation(() -> insertOpenConsent(artist, "v1", NOW));
    }

    /** 허용하는 UPDATE는 열린 기간을 한 번 닫는 것뿐이다. */
    @Test
    void aConsentCanOnlyBeClosedOnce() {
        insertOpenConsent(artist, "v1", NOW);
        assertRejectedAsCheckViolation(() -> updateConsent("consent_version = 'v2'"));
        assertRejectedAsCheckViolation(() -> updateConsent("consented_at = consented_at - INTERVAL '1 day'"));
        assertRejectedAsCheckViolation(() -> updateConsent("artist_id = '" + partner.getId() + "'"));
        assertRejectedAsCheckViolation(
                () -> updateConsent("consent_version = 'v2', ended_at = consented_at, end_reason = 'SUPERSEDED'"));

        updateConsent("ended_at = consented_at, end_reason = 'WITHDRAWN'");

        assertRejectedAsCheckViolation(() -> updateConsent("ended_at = consented_at + INTERVAL '1 day'"));
        assertRejectedAsCheckViolation(() -> updateConsent("ended_at = NULL, end_reason = NULL"));
    }

    @Test
    void anArtistCannotHaveTwoOpenConsents() {
        insertOpenConsent(artist, "v1", NOW);

        assertThatThrownBy(() -> insertOpenConsent(artist, "v1", NOW)).isInstanceOf(DuplicateKeyException.class);
    }

    /** 서버 사이 시계가 어긋나 끄는 쪽이 동의 시각보다 이른 시각을 쓸 수 있다. */
    @Test
    void closingWithAClockBehindTheConsentTimeEndsItAtTheConsentTime() throws Exception {
        insertOpenConsent(artist, "v0", NOW.plusSeconds(60));
        turnOn(artist, "v1", 0).andExpect(status().isOk());
        clock.set(NOW.minusSeconds(60));
        turnOff(artist).andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForList(
                        "SELECT ended_at = consented_at FROM ai_analysis_consents WHERE artist_id = ?",
                        Boolean.class,
                        artist.getId()))
                .containsExactly(true, true);
    }

    private void updateConsent(String assignment) {
        jdbcTemplate.update("UPDATE ai_analysis_consents SET " + assignment + " WHERE artist_id = ?", artist.getId());
    }

    private static void assertRejectedAsCheckViolation(ThrowingCallable write) {
        assertThatThrownBy(write)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo(CHECK_VIOLATION));
    }
}
