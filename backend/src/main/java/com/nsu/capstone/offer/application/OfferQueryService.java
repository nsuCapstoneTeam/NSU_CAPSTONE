package com.nsu.capstone.offer.application;

import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.repository.OfferRow;
import com.nsu.capstone.profileimage.ProfileImageUrl;
import com.nsu.capstone.profileimage.ProfileImages;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** 섭외 건 목록. 트랜잭션을 열지 않는다(이미지 서명이 트랜잭션 밖이어야 한다, 계약 22 §3.1). */
@Service
@RequiredArgsConstructor
public class OfferQueryService {

    private final OfferListReader reader;
    private final ProfileImages profileImages;

    /** 아티스트가 자기 섭외 건을 본다. {@code initiator}·{@code eventId}가 null이면 거르지 않는다. */
    public Page<MyOfferView> myOffers(UUID artistId, OfferInitiator initiator, UUID eventId, int page, int size) {
        PageRequest request = PageRequest.of(page, size);
        OfferListReader.MineSnapshot snapshot =
                reader.readForArtist(artistId, initiator, eventId, request.getOffset(), size);
        return new PageImpl<>(snapshot.views(), request, snapshot.total());
    }

    /** 등록자가 자기 행사의 섭외 건을 본다. {@code initiator}가 null이면 둘 다다. */
    public Page<EventOfferView> eventOffers(
            UUID eventPartnerId, UUID eventId, OfferInitiator initiator, int page, int size) {
        PageRequest request = PageRequest.of(page, size);
        OfferListReader.EventSnapshot snapshot =
                reader.readForEvent(eventPartnerId, eventId, initiator, request.getOffset(), size);
        Map<UUID, ProfileImageUrl> images = profileImages.ofArtists(
                snapshot.rows().stream().map(OfferRow::artistId).toList());
        return new PageImpl<>(
                snapshot.rows().stream()
                        .map(row -> new EventOfferView(
                                row,
                                snapshot.eventRevision(),
                                snapshot.profiles().get(row.artistId()),
                                images.get(row.artistId()),
                                snapshot.trustProfiles().get(row.artistId())))
                        .toList(),
                request,
                snapshot.total());
    }
}
