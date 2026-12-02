package com.nsu.capstone.identity.signup;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.nsu.capstone.SignupTestTerms;
import com.nsu.capstone.global.exception.*;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.verification.VerificationAlertService;
import com.nsu.capstone.identity.verification.VerificationChannel;
import com.nsu.capstone.identity.verification.config.SignupSendRedisProperties;
import com.nsu.capstone.identity.verification.port.*;
import java.time.*;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SignupSendPreflightTest {
    @Test
    void rejectedOrFailedCompensationNeverEscapesToTheCaller() throws Exception {
        var sessions = mock(SignupSessionStore.class);
        var challenges = mock(VerificationChallengeStore.class);
        var attempted = new CountDownLatch(1);
        doAnswer(call -> {
                    attempted.countDown();
                    throw new org.springframework.dao.QueryTimeoutException("unavailable");
                })
                .when(challenges)
                .cancel(anyString(), any(), anyString(), anyString(), eq(true));
        var preflight = new SignupSendPreflight(
                sessions,
                challenges,
                new SignupSendRedisProperties(Duration.ofMillis(200), Duration.ofMillis(250), Duration.ofMillis(800)),
                () -> {});
        preflight.cancelUnsentLater("session", VerificationChannel.EMAIL, "generation", "recipient");
        assertTrue(attempted.await(1, TimeUnit.SECONDS));
        preflight.close();
        reset(challenges);
        assertDoesNotThrow(
                () -> preflight.cancelUnsentLater("session", VerificationChannel.EMAIL, "generation", "recipient"));
        verifyNoInteractions(challenges);
    }

    // 마감 계산은 가짜 시계로 고정한다. 실제 시간에 기대면 부하가 걸렸을 때 예약 전에 마감이 지나 불안정해진다(NSU-184).
    // 가짜 시계로 계산한 남은 마감은 Future.get의 실제 대기 한도로도 쓰인다. 그래서 값을 초 단위로 크게 잡아
    // 부하로 스레드 배정이 늦어도 각 단계가 실제 시간 초과에 걸리지 않게 한다.
    @Test
    void sharedDeadlineIncludesEarlierStagesAndLateReservationNeverStartsDelivery() {
        var fixture = new DeadlineFixture();
        fixture.sessionLookupTakes(Duration.ofSeconds(6));
        // 단계 하나로는 명령 한도(8s)와 공유 마감(10s) 안이지만, 앞 단계 6s를 더하면 공유 마감을 넘는다.
        // 실제 대기 한도는 조회 8s, issue 4s다.
        when(fixture.issueCall()).thenAnswer(inv -> {
            fixture.reserved.countDown();
            fixture.advance(Duration.ofSeconds(5));
            return ChallengeIssueResult.ISSUED;
        });
        when(fixture.challenges.startDelivery(anyString(), any(), anyString(), any()))
                .thenReturn(true);
        try (var preflight = spy(fixture.preflight(Duration.ofSeconds(8), Duration.ofSeconds(10)))) {
            var failure = assertThrows(BusinessException.class, () -> fixture.issue(preflight));
            assertEquals(ErrorCode.VERIFICATION_DELIVERY_FAILED, failure.getErrorCode());
            assertEquals(0, fixture.reserved.getCount(), "issue must be reserved before the shared deadline");
            // 실제 cancel은 별도 스레드에서 돌아 아래 verify보다 늦을 수 있다. 요청 스레드에서 보상을 요청했는지로 확인한다.
            verify(preflight, never()).cancelUnsentLater(anyString(), any(), anyString(), anyString());
            fixture.verifyNothingStartedAfterTheLateReservation();
        }
    }

    @Test
    void hungStageWaitsOnlyForTheRemainingSharedDeadline() throws Exception {
        var fixture = new DeadlineFixture();
        // 조회 단계의 실제 대기 한도는 보통 공유 마감 10s다. 조회 콜백이 호출 쪽의 한도 계산보다 먼저 시계를 앞당겨도
        // 남은 1s가 한도로 남는다. 조회 뒤에는 남은 마감 1s만 실제로 기다린다.
        fixture.sessionLookupTakes(Duration.ofSeconds(9));
        var release = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        // 명령 한도(20s)보다 오래 멈춘다. 대기가 명령 한도로 잡히면 아래 시간 단언이 실패한다.
        when(fixture.issueCall()).thenAnswer(inv -> {
            fixture.reserved.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
                return ChallengeIssueResult.ISSUED;
            } finally {
                finished.countDown();
            }
        });
        try (var preflight = fixture.preflight(Duration.ofSeconds(20), Duration.ofSeconds(10))) {
            long start = System.nanoTime();
            var failure = assertThrows(BusinessException.class, () -> fixture.issue(preflight));
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertEquals(ErrorCode.VERIFICATION_DELIVERY_FAILED, failure.getErrorCode());
            // 마감 전에 예약이 잡히는지는 위 테스트가 본다. 여기서는 issue에 들어간 것만 기다려 확인한다.
            assertTrue(fixture.reserved.await(5, TimeUnit.SECONDS), "issue must be attempted");
            // 남은 마감은 1s다. 부하 여유로 2s를 더 두고, 그보다 긴 대기(명령 한도 20s, 잘못 계산한 한도 등)는 실패시킨다.
            assertTrue(millis < 3_000, "Wait must be bounded by the remaining shared deadline: " + millis);
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            fixture.verifyNothingStartedAfterTheLateReservation();
        } finally {
            release.countDown();
        }
    }

    private static final class DeadlineFixture {
        final SignupSessionStore sessions = mock(SignupSessionStore.class);
        final VerificationChallengeStore challenges = mock(VerificationChallengeStore.class);
        final EmailSender email = mock(EmailSender.class);
        final SmsSender sms = mock(SmsSender.class);
        final CountDownLatch reserved = new CountDownLatch(1);
        final AtomicLong now = new AtomicLong(1_000_000_000L);
        final SignupVerificationProperties properties = new SignupVerificationProperties(
                Duration.ofMinutes(5),
                Duration.ofSeconds(60),
                5,
                6,
                "test-only-secret",
                java.util.List.of("service:v1", "privacy:v1"),
                5,
                20,
                10,
                300,
                80,
                10);

        void advance(Duration duration) {
            now.addAndGet(duration.toNanos());
        }

        void sessionLookupTakes(Duration duration) {
            when(sessions.findById("session")).thenAnswer(inv -> {
                advance(duration);
                return Optional.of(SignupSession.createArtist("session", "test@example.com", "01012345678")
                        .withConsent(SignupTestTerms.consent()));
            });
        }

        ChallengeIssueResult issueCall() {
            return challenges.issue(
                    anyString(), any(), any(), anyString(), anyString(), anyString(), any(), anyString(), anyString());
        }

        SignupSendPreflight preflight(Duration commandTimeout, Duration totalTimeout) {
            return new SignupSendPreflight(
                    sessions,
                    challenges,
                    new SignupSendRedisProperties(Duration.ofMillis(200), commandTimeout, totalTimeout),
                    () -> {},
                    now::get);
        }

        void issue(SignupSendPreflight preflight) {
            var otp = mock(OtpCodeGenerator.class);
            when(otp.generate()).thenReturn("123456");
            new SignupVerificationChallenges(
                            sessions,
                            challenges,
                            otp,
                            new OtpDigestService(properties),
                            email,
                            sms,
                            properties,
                            Clock.systemUTC(),
                            mock(VerificationAlertService.class),
                            preflight)
                    .issue("session", UserRole.ARTIST, VerificationChannel.EMAIL, "127.0.0.1");
        }

        void verifyNothingStartedAfterTheLateReservation() {
            verify(challenges, never()).startDelivery(anyString(), any(), anyString(), any());
            verify(challenges, never()).cancel(anyString(), any(), anyString(), anyString(), anyBoolean());
            verify(challenges, never()).retryAfterCooldown(any(), anyString());
            verifyNoInteractions(email, sms);
        }
    }
}
