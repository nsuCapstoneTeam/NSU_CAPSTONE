package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class AiRetryPolicyTest {

    /** 마감 25초, 연결 2초, 읽기 10초, 재확인 2초. */
    private final AiRetryPolicy policy = new AiRetryPolicy(seconds(2), seconds(10), seconds(25), seconds(2));

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = true)
    void resendsA503UnlessItSaysItIsNotRetryable(Boolean retryable) {
        assertThat(policy.afterFailure(http(503, retryable, null), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Resend(Duration.ZERO));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 413, 415, 422})
    void neverResendsARejectedRequestEvenIfMarkedRetryable(int status) {
        assertThat(policy.afterFailure(http(status, true, null), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Unavailable());
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503})
    void neverResendsAnErrorMarkedNotRetryable(int status) {
        assertThat(policy.afterFailure(http(status, false, null), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Unavailable());
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 500, 502, 504})
    void resendsAnyOtherStatusOnlyIfMarkedRetryable(int status) {
        assertThat(policy.afterFailure(http(status, null, null), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Unavailable());
        assertThat(policy.afterFailure(http(status, true, null), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Resend(Duration.ZERO));
    }

    @Test
    void neverResendsASecondTime() {
        assertThat(policy.afterFailure(http(503, true, null), 2, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Unavailable());
        assertThat(policy.afterFailure(new AiRetryPolicy.Failure.ConnectFailed(), 2, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Unavailable());
    }

    @Test
    void resendsAfterAFailedConnection() {
        assertThat(policy.afterFailure(new AiRetryPolicy.Failure.ConnectFailed(), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Resend(Duration.ZERO));
    }

    @Test
    void reportsAReadTimeoutWithoutResending() {
        assertThat(policy.afterFailure(new AiRetryPolicy.Failure.ReadTimedOut(), 1, seconds(11)))
                .isEqualTo(new AiRetryPolicy.Decision.TimedOut());
    }

    @Test
    void neverResendsAnInvalidResponse() {
        assertThat(policy.afterFailure(new AiRetryPolicy.Failure.InvalidResponse(), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Unavailable());
    }

    @Test
    void waitsForRetryAfterBeforeResending() {
        assertThat(policy.afterFailure(http(429, true, seconds(8)), 1, seconds(1)))
                .isEqualTo(new AiRetryPolicy.Decision.Resend(seconds(8)));
    }

    @Test
    void resendsOnlyWhenWaitingRecheckingAndSendingStillFitTheDeadline() {
        AiRetryPolicy.Decision unavailable = new AiRetryPolicy.Decision.Unavailable();

        assertThat(policy.afterFailure(http(503, true, null), 1, seconds(11)))
                .isEqualTo(new AiRetryPolicy.Decision.Resend(Duration.ZERO));
        assertThat(policy.afterFailure(http(503, true, null), 1, seconds(11).plusMillis(1)))
                .isEqualTo(unavailable);
        assertThat(policy.afterFailure(
                        new AiRetryPolicy.Failure.ConnectFailed(),
                        1,
                        seconds(11).plusMillis(1)))
                .isEqualTo(unavailable);
        assertThat(policy.afterFailure(http(429, true, seconds(8)), 1, seconds(3)))
                .isEqualTo(new AiRetryPolicy.Decision.Resend(seconds(8)));
        assertThat(policy.afterFailure(
                        http(429, true, seconds(8)), 1, seconds(3).plusMillis(1)))
                .isEqualTo(unavailable);
        assertThat(policy.afterFailure(http(429, true, Duration.ofSeconds(Long.MAX_VALUE)), 1, seconds(1)))
                .isEqualTo(unavailable);
    }

    @Test
    void reportsATimeoutOnlyAfterTheWholeDeadlineHasPassed() {
        assertThat(policy.afterFailure(http(503, true, null), 1, seconds(25)))
                .isEqualTo(new AiRetryPolicy.Decision.Unavailable());
        assertThat(policy.afterFailure(http(503, true, null), 1, seconds(25).plusMillis(1)))
                .isEqualTo(new AiRetryPolicy.Decision.TimedOut());
        assertThat(policy.afterFailure(http(400, null, null), 1, seconds(26)))
                .isEqualTo(new AiRetryPolicy.Decision.TimedOut());
    }

    @Test
    void limitsTheRecheckToWhatLeavesRoomForAnotherAttempt() {
        assertThat(policy.recheckLimit(seconds(9))).contains(seconds(2));
        assertThat(policy.recheckLimit(seconds(12))).contains(seconds(1));
        assertThat(policy.recheckLimit(seconds(13))).isEmpty();
        assertThat(policy.recheckLimit(seconds(14))).isEmpty();
    }

    @Test
    void resendsAfterTheRecheckOnlyIfAWholeAttemptStillFits() {
        assertThat(policy.fitsAnotherAttempt(seconds(13))).isTrue();
        assertThat(policy.fitsAnotherAttempt(seconds(13).plusMillis(1))).isFalse();
    }

    private static AiRetryPolicy.Failure http(int status, Boolean retryable, Duration retryAfter) {
        return new AiRetryPolicy.Failure.HttpError(status, retryable, retryAfter);
    }

    private static Duration seconds(long seconds) {
        return Duration.ofSeconds(seconds);
    }
}
