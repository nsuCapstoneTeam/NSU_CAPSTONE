package com.nsu.capstone.identity.signup;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.verification.VerificationAlertService;
import com.nsu.capstone.identity.verification.VerificationChannel;
import com.nsu.capstone.identity.verification.port.EmailSender;
import com.nsu.capstone.identity.verification.port.SmsSender;
import com.nsu.capstone.identity.verification.port.VerificationDeliveryException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Issues and confirms signup verification codes. Code generation, digests, reservations and delivery compensation
 * stay inside this module; callers only name the session, channel and request address.
 */
@Service
public class SignupVerificationChallenges {

    private static final Logger log = LoggerFactory.getLogger(SignupVerificationChallenges.class);

    private final SignupSessionStore signupSessionStore;
    private final VerificationChallengeStore challengeStore;
    private final OtpCodeGenerator codeGenerator;
    private final OtpDigestService digestService;
    private final EmailSender emailSender;
    private final SmsSender smsSender;
    private final SignupVerificationProperties properties;
    private final Clock clock;
    private final VerificationAlertService alerts;
    private final SignupSendPreflight preflight;

    SignupVerificationChallenges(
            SignupSessionStore signupSessionStore,
            VerificationChallengeStore challengeStore,
            OtpCodeGenerator codeGenerator,
            OtpDigestService digestService,
            EmailSender emailSender,
            SmsSender smsSender,
            SignupVerificationProperties properties,
            Clock clock,
            VerificationAlertService alerts,
            SignupSendPreflight preflight) {
        this.signupSessionStore = signupSessionStore;
        this.challengeStore = challengeStore;
        this.codeGenerator = codeGenerator;
        this.digestService = digestService;
        this.emailSender = emailSender;
        this.smsSender = smsSender;
        this.properties = properties;
        this.clock = clock;
        this.alerts = alerts;
        this.preflight = preflight;
    }

    /** Sends a new code to the session's own destination unless that channel is already verified. */
    public void issue(
            String signupSessionId, UserRole expectedRole, VerificationChannel channel, String remoteAddress) {
        long deadline = preflight.deadline();
        SignupSession session = preflight
                .await(deadline, () -> preflight.sessions().findById(signupSessionId))
                .orElseThrow(() -> new BusinessException(ErrorCode.SIGNUP_SESSION_INVALID));
        if (session.role() != expectedRole) throw new BusinessException(ErrorCode.SIGNUP_SESSION_INVALID);
        if (verified(session, channel)) {
            return;
        }
        issueAndSend(
                session.signupSessionId(),
                expectedRole,
                channel,
                destination(session, channel),
                remoteAddress,
                deadline);
    }

    /**
     * 탈퇴 재인증 코드를 보낸다(ADR authentication/02 D9). 가입과 같은 TTL·재전송 대기·발송 한도를 같은 키로 센다. 코드는 계정과 탈퇴 용도에 묶여
     * 가입 인증이나 다른 계정에는 쓸 수 없다.
     */
    public void issueForWithdrawal(UUID userId, UserRole role, String phone, String remoteAddress) {
        issueAndSend(
                withdrawalOwner(userId), role, VerificationChannel.PHONE, phone, remoteAddress, preflight.deadline());
    }

    /** 탈퇴 재인증 코드를 확인하고 없앤다. 맞지 않으면 가입 인증과 같은 오류를 던진다. */
    public void consumeForWithdrawal(UUID userId, UserRole role, String phone, String code, String remoteAddress) {
        try {
            verify(withdrawalOwner(userId), role, VerificationChannel.PHONE, phone, code, remoteAddress);
        } catch (DataAccessException failure) {
            log.warn("Redis 장애로 탈퇴 인증 확인을 막았습니다. 원인 타입: {}", failure.getClass().getName());
            throw new BusinessException(ErrorCode.RATE_LIMIT_UNAVAILABLE);
        }
    }

    /** 가입 세션 ID 자리에 쓰는 값. 가입 API는 세션을 먼저 찾으므로 이 값을 보내도 여기까지 오지 못한다. */
    private static String withdrawalOwner(UUID userId) {
        return SignupSessionLua.WITHDRAWAL_OWNER_PREFIX + userId;
    }

    /** Marks the channel verified when the code matches the latest delivered or recoverable challenge. */
    public void confirm(
            String signupSessionId,
            UserRole expectedRole,
            VerificationChannel channel,
            String code,
            String remoteAddress) {
        try {
            SignupSession session = signupSessionStore
                    .findById(signupSessionId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.SIGNUP_SESSION_INVALID));
            if (session.role() != expectedRole) {
                throw new BusinessException(ErrorCode.SIGNUP_SESSION_INVALID);
            }
            if (verified(session, channel)) {
                return;
            }
            verify(
                    session.signupSessionId(),
                    expectedRole,
                    channel,
                    destination(session, channel),
                    code,
                    remoteAddress);
        } catch (DataAccessException failure) {
            log.warn("Redis 장애로 가입 인증 확인을 막았습니다. 원인 타입: {}", failure.getClass().getName());
            throw new BusinessException(ErrorCode.RATE_LIMIT_UNAVAILABLE);
        }
    }

    private static boolean verified(SignupSession session, VerificationChannel channel) {
        return channel == VerificationChannel.EMAIL ? session.emailVerified() : session.phoneVerified();
    }

    private static String destination(SignupSession session, VerificationChannel channel) {
        return channel == VerificationChannel.EMAIL ? session.email() : session.phone();
    }

    private void issueAndSend(
            String ownerId,
            UserRole expectedRole,
            VerificationChannel channel,
            String destination,
            String remoteAddress,
            long deadline) {
        String code = codeGenerator.generate();
        String generationId = UUID.randomUUID().toString();
        String destinationDigest = digestService.destinationDigest(channel, destination);
        String codeDigest = digestService.codeDigest(ownerId, channel, destination, generationId, code);

        String recipient = digestService.rateLimitDestinationDigest(channel, destination);
        ChallengeIssueResult result = preflight.await(
                deadline,
                () -> preflight
                        .challenges()
                        .issue(
                                ownerId,
                                expectedRole,
                                channel,
                                codeDigest,
                                destinationDigest,
                                generationId,
                                Instant.now(clock),
                                recipient,
                                digestService.clientIpDigest(remoteAddress)));
        switch (result) {
            case SESSION_INVALID -> throw new BusinessException(ErrorCode.SIGNUP_SESSION_INVALID);
            case ALREADY_VERIFIED -> {
                return;
            }
            case ISSUED -> send(ownerId, channel, destination, code, generationId, recipient, deadline);
        }
    }

    private void send(
            String signupSessionId,
            VerificationChannel channel,
            String destination,
            String code,
            String generationId,
            String recipient,
            long deadline) {
        try {
            boolean started = preflight.await(
                    deadline,
                    () -> preflight
                            .challenges()
                            .startDelivery(signupSessionId, channel, generationId, Instant.now(clock)));
            if (!started) throw new BusinessException(ErrorCode.VERIFICATION_DELIVERY_FAILED);
            preflight.check(deadline);
        } catch (BusinessException failure) {
            preflight.cancelUnsentLater(signupSessionId, channel, generationId, recipient);
            throw failure;
        }
        try {
            if (channel == VerificationChannel.EMAIL) {
                emailSender.sendVerificationCode(destination, code, properties.otpTtl());
            } else {
                smsSender.sendVerificationCode(
                        digestService.canonicalMobileNumber(destination), code, properties.otpTtl());
            }
        } catch (VerificationDeliveryException exception) {
            if (exception.unexpected())
                log.error(
                        "가입 인증 발송 예외. 채널: {}, 원인 타입: {}, 위치: {}",
                        channel,
                        exception.failureType(),
                        exception.failureLocation());
            if (exception.outcome() != VerificationDeliveryException.Outcome.PREPARATION_FAILED)
                alerts.providerFailure(channel);
            switch (exception.outcome()) {
                case UNKNOWN ->
                    log.warn("가입 인증 코드 발송 결과를 확인할 수 없습니다. 채널: {}, 원인 타입: {}", channel, exception.failureType());
                case PREPARATION_FAILED -> throw preparationFailure(signupSessionId, channel, generationId, recipient);
                case REJECTED, NOT_SENT ->
                    throw deliveryFailure(
                            signupSessionId,
                            channel,
                            generationId,
                            recipient,
                            exception.outcome() == VerificationDeliveryException.Outcome.NOT_SENT);
            }
        } catch (RuntimeException exception) {
            var safe = new VerificationDeliveryException(
                    VerificationDeliveryException.Outcome.PREPARATION_FAILED, exception);
            log.error("가입 인증 발송 준비 예외. 채널: {}, 원인 타입: {}, 위치: {}", channel, safe.failureType(), safe.failureLocation());
            throw preparationFailure(signupSessionId, channel, generationId, recipient);
        }
        try {
            challengeStore.promote(signupSessionId, channel, generationId, recipient);
        } catch (DataAccessException exception) {
            log.warn("가입 인증 코드 발송 결과를 저장하지 못했습니다. 채널: {}", channel);
        }
    }

    private IllegalStateException preparationFailure(
            String id, VerificationChannel channel, String generation, String recipient) {
        try {
            challengeStore.cancel(id, channel, generation, recipient, true);
        } catch (DataAccessException cleanupFailure) {
            log.warn("가입 인증 코드의 미발송 예약을 정리하지 못했습니다. 채널: {}", channel);
        }
        return new IllegalStateException("가입 인증 코드 요청을 준비하지 못했습니다");
    }

    private BusinessException deliveryFailure(
            String signupSessionId,
            VerificationChannel channel,
            String generationId,
            String recipient,
            boolean refundAll) {
        try {
            challengeStore.cancel(signupSessionId, channel, generationId, recipient, refundAll);
            return new BusinessException(
                    ErrorCode.VERIFICATION_DELIVERY_FAILED, challengeStore.retryAfterCooldown(channel, recipient));
        } catch (DataAccessException exception) {
            log.warn("가입 인증 코드 발송 실패를 Redis에 정리하지 못했습니다. 채널: {}", channel);
            return new BusinessException(ErrorCode.VERIFICATION_DELIVERY_FAILED);
        }
    }

    private void verify(
            String id,
            UserRole expectedRole,
            VerificationChannel channel,
            String destination,
            String code,
            String remoteAddress) {
        Instant now = Instant.now(clock);
        String destinationDigest = digestService.destinationDigest(channel, destination);
        String recipient = digestService.rateLimitDestinationDigest(channel, destination);
        String ipDigest = digestService.clientIpDigest(remoteAddress);
        var active = challengeStore.find(id, channel, now);
        var pending = challengeStore.findRecoverable(id, channel, now);
        ChallengeVerificationResult result = challengeStore.verifyCandidates(
                id,
                expectedRole,
                channel,
                active.map(c -> c.generationId()).orElse(""),
                active.map(c -> digestService.codeDigest(id, channel, destination, c.generationId(), code))
                        .orElse(""),
                pending.map(c -> c.generationId()).orElse(""),
                pending.map(c -> digestService.codeDigest(id, channel, destination, c.generationId(), code))
                        .orElse(""),
                destinationDigest,
                recipient,
                ipDigest,
                now);
        switch (result) {
            case VERIFIED, ALREADY_VERIFIED -> {
                return;
            }
            case SESSION_INVALID -> throw new BusinessException(ErrorCode.SIGNUP_SESSION_INVALID);
            case EXPIRED -> throw new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED);
            case INVALID -> throw new BusinessException(ErrorCode.VERIFICATION_CODE_INVALID);
            case ATTEMPT_LIMIT_EXCEEDED -> throw new BusinessException(ErrorCode.VERIFICATION_ATTEMPT_LIMIT_EXCEEDED);
        }
    }
}
