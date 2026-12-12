package com.nsu.capstone.offer.presentation.dto;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.domain.OfferStatus;
import com.nsu.capstone.offer.repository.OfferRow;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** 섭외 건(계약 22 §2.4). */
public record OfferResponse(
        UUID id,
        UUID eventId,
        UUID artistId,
        OfferInitiator initiator,
        OfferStatus status,
        long fee,
        @Schema(types = {"string", "null"}) String message,
        String createdAt,
        @Schema(types = {"string", "null"}) String closedAt,
        boolean isEventUpdated) {

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");

    /** {@code eventRevision}은 지금 행사의 revision이다. 보낼 때의 값과 다르면 행사가 바뀐 것이다. */
    public static OfferResponse of(OfferRow row, long eventRevision) {
        return new OfferResponse(
                row.id(),
                row.eventId(),
                row.artistId(),
                row.initiator(),
                row.status(),
                row.fee(),
                row.message(),
                timestamp(row.createdAt()),
                row.closedAt() == null ? null : timestamp(row.closedAt()),
                row.eventRevision() != eventRevision);
    }

    private static String timestamp(Instant instant) {
        return TIMESTAMP.format(instant.atZone(Event.ZONE));
    }
}
