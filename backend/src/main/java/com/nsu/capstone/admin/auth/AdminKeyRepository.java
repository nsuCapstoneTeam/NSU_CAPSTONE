package com.nsu.capstone.admin.auth;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 운영자 키 조회. 앱은 운영자와 키를 읽기만 한다. */
@Repository
@RequiredArgsConstructor
class AdminKeyRepository {

    private final JdbcClient jdbc;

    /** 키 해시로 인덱스 조회 한 번. 폐기·만료 키와 비활성 운영자의 키는 빈 값이다. */
    Optional<AdminOperator> findActive(byte[] digest, Instant now) {
        return jdbc.sql("""
                        SELECT k.operator_login, k.id
                        FROM admin_api_keys k
                        JOIN admin_operators o ON o.login = k.operator_login
                        WHERE k.key_digest = :digest
                          AND k.revoked_at IS NULL
                          AND k.expires_at > :now
                          AND o.disabled_at IS NULL
                        """)
                .param("digest", digest)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query((row, number) -> new AdminOperator(
                        new OperatorLogin(row.getString("operator_login")), row.getObject("id", UUID.class)))
                .optional();
    }
}
