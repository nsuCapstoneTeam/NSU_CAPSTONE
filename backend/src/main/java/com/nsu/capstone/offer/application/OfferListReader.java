package com.nsu.capstone.offer.application;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.application.PrivateEventVisibility;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.domain.OfferStatus;
import com.nsu.capstone.offer.repository.MyOfferRow;
import com.nsu.capstone.offer.repository.OfferRow;
import com.nsu.capstone.offer.repository.OfferTable;
import com.nsu.capstone.trust.profile.application.TrustProfileQueryService;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private final PrivateEventVisibility privateEventVisibility;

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

    /**
     * 아티스트의 목록을 읽고, 장소·선택정보를 줄일 항목을 정한다. 호출자가 ACTIVE가 아니면 PRIVATE 행사는 모두 줄이고
     * 판정은 부르지 않는다. ACTIVE면 끝난 섭외 건의 PRIVATE 행사만 모아 판정을 한 번 부른다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    MineSnapshot readForArtist(UUID artistId, OfferInitiator initiator, UUID eventId, long offset, int limit) {
        List<MyOfferRow> rows = table.findPageForArtist(artistId, initiator, eventId, offset, limit);
        long total = table.countForArtist(artistId, initiator, eventId);
        boolean anyPrivate = rows.stream().anyMatch(row -> row.event().visibility() == Visibility.PRIVATE);
        boolean active = !anyPrivate || table.isActive(artistId);
        List<UUID> candidates = !active
                ? List.of()
                : rows.stream()
                        .filter(row -> row.offer().status() != OfferStatus.SENT)
                        .filter(row -> row.event().visibility() == Visibility.PRIVATE)
                        .map(row -> row.offer().eventId())
                        .distinct()
                        .toList();
        Set<UUID> visible = candidates.isEmpty() ? Set.of() : privateEventVisibility.visibleAmong(artistId, candidates);
        List<MyOfferView> views = rows.stream()
                .map(row -> new MyOfferView(row.offer(), row.event(), reduced(row, active, visible)))
                .toList();
        return new MineSnapshot(views, total);
    }

    private static boolean reduced(MyOfferRow row, boolean active, Set<UUID> visible) {
        if (row.event().visibility() != Visibility.PRIVATE) {
            return false;
        }
        if (!active) {
            return true;
        }
        return row.offer().status() != OfferStatus.SENT
                && !visible.contains(row.offer().eventId());
    }

    record MineSnapshot(List<MyOfferView> views, long total) {}

    /** 프로필이 없는 아티스트는 {@code profiles}에 키가 없다. */
    record EventSnapshot(
            List<OfferRow> rows,
            long total,
            long eventRevision,
            Map<UUID, SavedArtistProfile> profiles,
            Map<UUID, TrustProfile> trustProfiles) {}
}
