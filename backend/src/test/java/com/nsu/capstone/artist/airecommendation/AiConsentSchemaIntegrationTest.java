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

    private static void assertRejectedAsCheckViolation(ThrowingCallable write) {
        assertThatThrownBy(write)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo(CHECK_VIOLATION));
    }
}
