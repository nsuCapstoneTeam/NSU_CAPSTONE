package com.nsu.capstone.offer.presentation.dto;

import com.nsu.capstone.offer.application.EventOfferView;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.domain.OfferStatus;
import com.nsu.capstone.partner.savedartist.presentation.dto.SavedArtistCard;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** 등록자 목록의 항목(계약 22 §3.1). 섭외 건 필드에 아티스트 카드와 Trust Profile이 더해진다. */
public record EventOfferResponse(
        UUID id,
        UUID eventId,
        UUID artistId,
        OfferInitiator initiator,
        OfferStatus status,
        long fee,
        @Schema(types = {"string", "null"}) String message,
        String createdAt,
        @Schema(types = {"string", "null"}) String closedAt,
        boolean isEventUpdated,
        SavedArtistCard artist,
        TrustProfile trustProfile) {

    public static EventOfferResponse from(EventOfferView view) {
        OfferResponse offer = OfferResponse.of(view.offer(), view.eventRevision());
        return new EventOfferResponse(
                offer.id(),
                offer.eventId(),
                offer.artistId(),
                offer.initiator(),
                offer.status(),
                offer.fee(),
                offer.message(),
                offer.createdAt(),
                offer.closedAt(),
                offer.isEventUpdated(),
                SavedArtistCard.of(view.profile(), view.profileImageUrl()),
                view.trustProfile());
    }
}
