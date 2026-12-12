package com.nsu.capstone.identity.withdrawal;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.signup.RedisPublicRequestLimitStore;
import com.nsu.capstone.identity.signup.SignupVerificationChallenges;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 회원 탈퇴(API 19, ADR authentication/02). 재인증을 마친 뒤 한 트랜잭션에서 DB 함수 {@code withdraw_account()}를 부른다. 무엇을 어떤 순서로
 * 지우는지는 그 함수에 있고, 운영자 runbook도 같은 함수를 부른다.
 */
@Slf4j
@Service
class AccountWithdrawalService {

    private static final int ATTEMPTS = 3;
    private static final String LOCK_WAIT = "3s";
    private static final String STATEMENT_LIMIT = "5s";
    /** 교착과 잠금 대기 초과는 롤백됐으므로 처음부터 다시 한다(D4) */
    private static final Set<String> RETRYABLE = Set.of("40P01", "55P03");

    private static final String STATEMENT_TIMEOUT = "57014";

    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final RedisPublicRequestLimitStore passwordLimits;
    private final SignupVerificationChallenges challenges;
    private final TransactionTemplate transaction;

    AccountWithdrawalService(
            JdbcClient jdbc,
            PasswordEncoder passwordEncoder,
            RedisPublicRequestLimitStore passwordLimits,
            SignupVerificationChallenges challenges,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.passwordLimits = passwordLimits;
        this.challenges = challenges;
        this.transaction = new TransactionTemplate(transactionManager);
        // 파기 함수는 READ COMMITTED가 아니면 거절한다
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 소셜 가입 계정에 등록된 휴대폰으로 탈퇴 인증번호를 보낸다. */
    void sendVerificationCode(UUID userId, String remoteAddress) {
        Account account = activeAccount(userId);
        if (account.passwordHash() != null) {
            throw new BusinessException(ErrorCode.WITHDRAWAL_METHOD_MISMATCH);
        }
        challenges.issueForWithdrawal(userId, account.role(), account.phone(), remoteAddress);
    }

    /** {@code password}와 {@code verificationCode} 중 정확히 하나가 있어야 한다. */
    void withdraw(UUID userId, String password, String verificationCode, String remoteAddress) {
        if (isBlank(password) == isBlank(verificationCode)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        Account account = activeAccount(userId);
        boolean passwordAccount = account.passwordHash() != null;
        if (passwordAccount == isBlank(password)) {
            throw new BusinessException(ErrorCode.WITHDRAWAL_METHOD_MISMATCH);
        }
        if (passwordAccount) {
            requirePassword(account, password, remoteAddress);
        } else {
            challenges.consumeForWithdrawal(userId, account.role(), account.phone(), verificationCode, remoteAddress);
        }
        erase(userId);
        log.info("회원 탈퇴를 처리했습니다. 회원: {}", userId);
    }

    /** 로그인과 같은 실패 한도로 센다. 훔친 Access Token으로 비밀번호를 계속 맞춰 보지 못한다. */
    private void requirePassword(Account account, String password, String remoteAddress) {
        String reservation = passwordLimits.login(account.email(), remoteAddress);
        if (reservation == null) {
            // Redis를 읽지 못하면 로그인은 계속하지만, 되돌릴 수 없는 탈퇴는 실패 한도 없이 비밀번호를 맞춰 보게 두지 않는다
            throw new BusinessException(ErrorCode.RATE_LIMIT_UNAVAILABLE);
        }
        if (!passwordEncoder.matches(password, account.passwordHash())) {
            throw new BusinessException(ErrorCode.WITHDRAWAL_PASSWORD_INVALID);
        }
        passwordLimits.loginSucceeded(reservation);
    }

    private Account activeAccount(UUID userId) {
        return jdbc.sql("SELECT email, phone, password_hash, role FROM users WHERE id = :userId AND status = 'ACTIVE'")
                .param("userId", userId)
                .query((rs, rowNum) -> new Account(
                        rs.getString("email"),
                        rs.getString("phone"),
                        rs.getString("password_hash"),
                        UserRole.valueOf(rs.getString("role"))))
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCESS_DENIED));
    }

    private void erase(UUID userId) {
        for (int attempt = 1; ; attempt++) {
            try {
                transaction.executeWithoutResult(status -> eraseOnce(userId));
                return;
            } catch (RuntimeException exception) {
                String state = sqlState(exception);
                boolean retryable = state != null && RETRYABLE.contains(state);
                if (!retryable && !STATEMENT_TIMEOUT.equals(state)) {
                    throw exception;
                }
                if (!retryable || attempt == ATTEMPTS) {
                    log.warn("회원 탈퇴를 시간 안에 처리하지 못했습니다. 시도: {}, SQL 상태: {}", attempt, state);
                    throw new BusinessException(ErrorCode.WITHDRAWAL_BUSY);
                }
                pause();
            }
        }
    }

    private void eraseOnce(UUID userId) {
        jdbc.sql("SELECT set_config('lock_timeout', :lock, true), set_config('statement_timeout', :statement, true)")
                .param("lock", LOCK_WAIT)
                .param("statement", STATEMENT_LIMIT)
                .query()
                .singleRow();
        // 재인증을 확인한 뒤 정지된 계정은 API로 탈퇴시키지 않는다. 운영자 창구에서 처리한다
        jdbc.sql("SELECT 1 FROM users WHERE id = :userId AND status = 'ACTIVE' FOR UPDATE")
                .param("userId", userId)
                .query(Integer.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCESS_DENIED));
        jdbc.sql("SELECT withdraw_account(:userId)")
                .param("userId", userId)
                .query(String.class)
                .single();
    }

    /** 겹친 트랜잭션이 끝날 틈을 두되 같은 간격으로 다시 부딪치지 않게 100~300ms를 쉰다. */
    private static void pause() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(100, 301));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.WITHDRAWAL_BUSY);
        }
    }

    private static String sqlState(Throwable throwable) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** {@code passwordHash}가 없으면 소셜 가입 계정이다. */
    private record Account(String email, String phone, String passwordHash, UserRole role) {}
}
