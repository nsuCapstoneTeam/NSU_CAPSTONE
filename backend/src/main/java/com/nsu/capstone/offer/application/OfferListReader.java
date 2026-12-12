package com.nsu.capstone.offer.application;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.repository.OfferRow;
import com.nsu.capstone.offer.repository.OfferTable;
import com.nsu.capstone.trust.profile.application.TrustProfileQueryService;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 목록·개수·프로필·Trust Profile을 한 DB 스냅숏에서 읽는다(계약 22 §3). 이미지 서명은 이 트랜잭션 밖에서 한다. */
@Component
@RequiredArgsConstructor
class OfferListReader {

    private final OfferTable table;
    private final EventAccess eventAccess;
    private final ArtistProfiles artistProfiles;
    private final TrustProfileQueryService trustProfiles;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    EventSnapshot readForEvent(UUID eventPartnerId, UUID eventId, OfferInitiator initiator, long offset, int limit) {
        Event event = eventAccess.load(eventId, eventPartnerId, EventAccess.Operation.OFFER_LIST);
        List<OfferRow> rows = table.findPageForEvent(eventId, initiator, offset, limit);
        long total = table.countForEvent(eventId, initiator);
        List<UUID> artistIds = rows.stream().map(OfferRow::artistId).toList();
        return new EventSnapshot(
                rows,
                total,
                event.getRevision(),
                artistProfiles.findByArtistIds(artistIds),
                trustProfiles.findByArtistIds(artistIds));
    }

    /** 프로필이 없는 아티스트는 {@code profiles}에 키가 없다. */
    record EventSnapshot(
            List<OfferRow> rows,
            long total,
            long eventRevision,
            Map<UUID, SavedArtistProfile> profiles,
            Map<UUID, TrustProfile> trustProfiles) {}
}
