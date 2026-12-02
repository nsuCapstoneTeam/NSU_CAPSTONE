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

    /** 키 해시로 인덱스 조회 한 번. 폐기·만료 키는 빈 값이다. */
    Optional<AdminOperator> findActive(byte[] digest, Instant now) {
        return jdbc.sql("""
                        SELECT operator_login, id
                        FROM admin_api_keys
                        WHERE key_digest = :digest
                          AND revoked_at IS NULL
                          AND expires_at > :now
                        """)
                .param("digest", digest)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query((row, number) -> new AdminOperator(
                        new OperatorLogin(row.getString("operator_login")), row.getObject("id", UUID.class)))
                .optional();
    }
}
