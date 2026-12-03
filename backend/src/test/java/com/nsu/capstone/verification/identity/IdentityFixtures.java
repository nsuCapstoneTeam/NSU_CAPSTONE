package com.nsu.capstone.verification.identity;

import com.nsu.capstone.identity.support.UuidV7Generator;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** 다른 모듈의 테스트가 쓰는 본인확인 기록. 지우는 것은 부른 테스트가 한다. */
public final class IdentityFixtures {

    /** {@code TestcontainersConfiguration}의 이름 암호화 키와 같다 */
    private static final byte[] TEST_NAME_KEY = new byte[32];

    private IdentityFixtures() {}

    /** 이름이 있는 MOCK 본인확인 기록을 남기고 그 ID를 돌려준다. */
    public static UUID recordMockVerification(JdbcTemplate jdbc, UuidV7Generator ids, UUID userId, String name) {
        UUID attemptId = ids.generate();
        UUID verificationId = ids.generate();
        jdbc.update("""
                INSERT INTO identity_verification_attempts
                    (id, user_id, status, rejection_reason, created_at, expires_at, closed_at)
                VALUES (?, ?, 'VERIFIED', NULL, now(), now() + interval '15 minutes', now())
                """, attemptId, userId);
        jdbc.update(
                """
                INSERT INTO identity_verifications
                    (id, user_id, attempt_id, source, mock_name_ciphertext, verified_at)
                VALUES (?, ?, ?, 'MOCK', ?, now())
                """,
                verificationId,
                userId,
                attemptId,
                new NameCipher(TEST_NAME_KEY).encrypt(IdentityName.of(name), userId));
        return verificationId;
    }
}
