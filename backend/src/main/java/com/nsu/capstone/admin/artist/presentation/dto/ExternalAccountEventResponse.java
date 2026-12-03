package com.nsu.capstone.admin.artist.presentation.dto;

import com.nsu.capstone.admin.artist.domain.ExternalAccountActor;
import com.nsu.capstone.admin.artist.domain.ExternalAccountEvent;
import com.nsu.capstone.admin.artist.domain.ExternalAccountEventType;
import com.nsu.capstone.admin.artist.domain.ExternalAccountRemovalReason;
import com.nsu.capstone.admin.artist.domain.ExternalPlatform;
import java.time.OffsetDateTime;
import java.util.UUID;

/** 외부 계정 연결 이력의 한 항목(계약 12 §4.2). */
public record ExternalAccountEventResponse(
        UUID eventId,
        UUID externalAccountId,
        ExternalPlatform platform,
        ExternalAccountEventType eventType,
        ExternalAccountActor actor,
        ExternalAccountRemovalReason reason,
        OffsetDateTime occurredAt) {

    public static ExternalAccountEventResponse from(ExternalAccountEvent event) {
        return new ExternalAccountEventResponse(
                event.eventId(),
                event.externalAccountId(),
                event.platform(),
                event.eventType(),
                event.actor(),
                event.reason(),
                SeoulTime.of(event.occurredAt()));
    }
}
