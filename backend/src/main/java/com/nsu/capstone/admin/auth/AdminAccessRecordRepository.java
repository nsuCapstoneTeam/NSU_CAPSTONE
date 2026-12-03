package com.nsu.capstone.admin.auth;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 관리자 API 접속기록. 앱은 추가만 하고 고치거나 지우지 않는다. */
@Repository
@RequiredArgsConstructor
class AdminAccessRecordRepository {

    private final JdbcClient jdbc;

    /** `subjectUserId`는 대상이 없는 요청이면 `null`이다. */
    void insert(UUID id, AdminOperator operator, UUID requestId, String route, UUID subjectUserId, Instant occurredAt) {
        jdbc.sql("""
                        INSERT INTO admin_access_records
                            (id, operator_login, api_key_id, request_id, route, subject_user_id, occurred_at)
                        VALUES (:id, :login, :keyId, :requestId, :route, :subjectUserId, :occurredAt)
                        """)
                .param("id", id)
                .param("login", operator.login().value())
                .param("keyId", operator.keyId())
                .param("requestId", requestId)
                .param("route", route)
                .param("subjectUserId", subjectUserId)
                .param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
                .update();
    }
}
