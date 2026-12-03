package com.nsu.capstone.admin.artist.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 외부 계정 연결·해제의 감사 기록 하나(계약 12 §4.2). 플랫폼 계정 ID는 담지 않는다.
 *
 * @param reason `actor`가 ARTIST이면 `null`, 그 밖이면 필수
 */
public record ExternalAccountEvent(
        UUID eventId,
        UUID externalAccountId,
        ExternalPlatform platform,
        ExternalAccountEventType eventType,
        ExternalAccountActor actor,
        ExternalAccountRemovalReason reason,
        Instant occurredAt) {

    public ExternalAccountEvent {
        if ((reason == null) != (actor == ExternalAccountActor.ARTIST)) {
            throw new IllegalArgumentException("외부 계정 사건의 사유가 행위자와 맞지 않는다: " + eventId);
        }
    }
}
