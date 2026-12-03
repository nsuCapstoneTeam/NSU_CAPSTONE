package com.nsu.capstone.admin.artist.presentation.dto;

import com.nsu.capstone.admin.artist.domain.EvidenceEvent;
import com.nsu.capstone.admin.artist.domain.EvidenceEventType;
import com.nsu.capstone.admin.artist.domain.EvidenceRevokeReason;
import com.nsu.capstone.admin.artist.domain.EvidenceVerificationType;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 증빙 확인 이력의 한 항목(계약 12 §4.1). */
public record EvidenceEventResponse(
        UUID eventId,
        UUID evidenceVerificationId,
        EvidenceVerificationType verificationType,
        EvidenceEventType eventType,
        String operator,
        EvidenceRevokeReason reason,
        OffsetDateTime occurredAt) {

    public static EvidenceEventResponse from(EvidenceEvent event) {
        return new EvidenceEventResponse(
                event.eventId(),
                event.evidenceVerificationId(),
                event.verificationType(),
                event.eventType(),
                event.operator().value(),
                event.reason(),
                SeoulTime.of(event.occurredAt()));
    }

    /** MVC 응답 DEBUG 로그처럼 객체를 문자열로 남기는 곳에 운영자 아이디가 나가지 않게 한다(ADR admin_system/00 13번). JSON에는 그대로 싣는다. */
    @Override
    public String toString() {
        return "EvidenceEventResponse[eventId=%s, evidenceVerificationId=%s, verificationType=%s, eventType=%s, operator=***, reason=%s, occurredAt=%s]"
                .formatted(eventId, evidenceVerificationId, verificationType, eventType, reason, occurredAt);
    }
}
