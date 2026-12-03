package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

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
