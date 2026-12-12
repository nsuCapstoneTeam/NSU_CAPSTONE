package com.nsu.capstone.offer.repository;

import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.domain.OfferStatus;
import java.time.Instant;
import java.util.UUID;

/** offers 표의 한 행. */
public record OfferRow(
        UUID id,
        UUID eventId,
        UUID eventPartnerId,
        UUID artistId,
        OfferInitiator initiator,
        OfferStatus status,
        long fee,
        String message,
        long eventRevision,
        Instant createdAt,
        Instant closedAt) {

    /** 보낸 쪽 사용자. 취소는 이 사람만 한다. */
    public UUID senderId() {
        return initiator == OfferInitiator.ARTIST ? artistId : eventPartnerId;
    }

    /** 받은 쪽 사용자. 거절은 이 사람만 한다. */
    public UUID receiverId() {
        return initiator == OfferInitiator.ARTIST ? eventPartnerId : artistId;
    }
}
