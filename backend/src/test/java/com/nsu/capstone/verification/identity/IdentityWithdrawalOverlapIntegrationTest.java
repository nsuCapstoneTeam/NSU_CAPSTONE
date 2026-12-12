package com.nsu.capstone.verification.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.withdrawal.WithdrawalOverlapTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 본인확인의 시작·확정이 탈퇴와 겹쳐도 시도와 기록이 남지 않는다(ADR authentication/02 D3, Verification). */
class IdentityWithdrawalOverlapIntegrationTest extends WithdrawalOverlapTestBase {

    @Autowired
    private IdentityVerificationRepository repository;

    @Test
    void 시도_저장_중에_탈퇴가_먼저_커밋하면_거절하고_행이_없다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        IdentityVerificationAttempt attempt = pending(artist);

        Future<Object> insert = writeDuringWithdrawal(artist, () -> {
            repository.insertAttempt(attempt);
            return null;
        });

        assertAccountNotActive(insert);
        assertThat(count("identity_verification_attempts", "user_id", artist)).isZero();
    }

    @Test
    void 시도_저장이_먼저면_탈퇴가_그_행을_지운다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        withdrawalDuringWrite(artist, "identity_verification_attempts", () -> {
            repository.insertAttempt(pending(artist));
            return null;
        });

        assertThat(count("identity_verification_attempts", "user_id", artist)).isZero();
    }

    @Test
    void 확정_중에_탈퇴가_먼저_커밋하면_거절하고_기록이_없다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        IdentityVerificationAttempt attempt = pending(artist);
        repository.insertAttempt(attempt);

        Future<Object> confirm = writeDuringWithdrawal(artist, () -> confirm(attempt));

        assertAccountNotActive(confirm);
        assertThat(count("identity_verifications", "user_id", artist)).isZero();
    }

    @Test
    void 확정이_먼저면_탈퇴가_기록과_시도를_지운다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        IdentityVerificationAttempt attempt = pending(artist);
        repository.insertAttempt(attempt);

        withdrawalDuringWrite(artist, "identity_verifications", () -> confirm(attempt));

        assertThat(count("identity_verifications", "user_id", artist)).isZero();
        assertThat(count("identity_verification_attempts", "user_id", artist)).isZero();
    }

    private IdentityVerificationAttempt pending(User user) {
        Instant now = clock.instant();
        return IdentityVerificationAttempt.pending(
                new IdentityVerificationId(uuidV7Generator.generate()),
                user.getId(),
                now,
                now.plus(Duration.ofMinutes(15)));
    }

    private Object confirm(IdentityVerificationAttempt attempt) {
        return repository.confirm(
                attempt.id(), attempt.userId(), clock.instant(), clock.instant(), IdentitySource.SANDBOX, null);
    }

    private static void assertAccountNotActive(Future<?> write) {
        assertThatThrownBy(write::get)
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(
                        IdentityVerificationException.class,
                        e -> assertThat(e.getReason()).isEqualTo(IdentityVerificationReason.ACCOUNT_NOT_ACTIVE));
    }
}
