package com.nsu.capstone.admin.auth;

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

    /** 키 해시로 인덱스 조회 한 번. */
    Optional<AdminOperator> findActive(byte[] digest) {
        return jdbc.sql("""
                        SELECT operator_login, id
                        FROM admin_api_keys
                        WHERE key_digest = :digest
                          AND revoked_at IS NULL
                        """)
                .param("digest", digest)
                .query((row, number) -> new AdminOperator(
                        new OperatorLogin(row.getString("operator_login")), row.getObject("id", UUID.class)))
                .optional();
    }
}
