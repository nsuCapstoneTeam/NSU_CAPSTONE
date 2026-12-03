package com.nsu.capstone.admin.artist.domain;

import com.nsu.capstone.admin.auth.OperatorLogin;
import java.time.Instant;
import java.util.UUID;

/**
 * 증빙 확인·취소의 감사 기록 하나(계약 12 §4.1). `operator`는 기록된 값이고 실행자의 증명이 아니다.
 *
 * @param reason `eventType`이 GRANTED이면 `null`, REVOKED이면 필수
 */
public record EvidenceEvent(
        UUID eventId,
        UUID evidenceVerificationId,
        EvidenceVerificationType verificationType,
        EvidenceEventType eventType,
        OperatorLogin operator,
        EvidenceRevokeReason reason,
        Instant occurredAt) {

    public EvidenceEvent {
        if ((reason == null) != (eventType == EvidenceEventType.GRANTED)) {
            throw new IllegalArgumentException("증빙 사건의 사유가 사건 종류와 맞지 않는다: " + eventId);
        }
    }
}
