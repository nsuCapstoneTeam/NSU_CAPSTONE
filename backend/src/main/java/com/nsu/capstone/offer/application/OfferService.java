package com.nsu.capstone.offer.application;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.domain.OfferStatus;
import com.nsu.capstone.offer.repository.OfferRow;
import com.nsu.capstone.offer.repository.OfferTable;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 지원·섭외 요청의 보내기, 취소, 거절(계약 22 §2, §4, ADR offers/00). */
@Service
@RequiredArgsConstructor
public class OfferService {

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final OfferTable table;
    private final AccountWriteAccess accountWriteAccess;
    private final IdentityVerifications identities;
    private final ArtistProfiles artistProfiles;
    private final EventAccess eventAccess;
    private final UuidV7Generator uuidV7Generator;

    /**
     * 아티스트가 행사에 지원한다. 한 시점(REPEATABLE READ)에서 읽고, 계정 상태 → 본인확인 → 프로필 → 본문 → 행사 → 등록자
     * 계정 순으로 확인한 뒤 넣는다(ADR offers/00 D7).
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public OfferRow apply(UUID artistId, UUID eventId, BigDecimal fee, String message) {
        table.limitLockWait();
        accountWriteAccess.requireActive(artistId);
        if (!identities.isVerifiedArtist(artistId)) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_REQUIRED);
        }
        if (!artistProfiles.findByArtistIds(Set.of(artistId)).containsKey(artistId)) {
            throw new BusinessException(ErrorCode.PROFILE_REQUIRED);
        }
        OfferContent content = OfferContent.of(fee, message);
        Event event = eventAccess.load(eventId, artistId, EventAccess.Operation.APPLY);
        if (!table.lockActiveUser(event.getEventPartnerId(), "EVENT_PARTNER")) {
            throw new BusinessException(ErrorCode.EVENT_NOT_FOUND);
        }
        return insertUnlessPairTaken(event, artistId, OfferInitiator.ARTIST, content);
    }

    /**
     * 등록자가 아티스트에게 섭외 요청을 보낸다. 계정 상태 → 본문 → 행사(쓰기 잠금) → 대상 아티스트 계정 순으로 확인한 뒤
     * 넣는다(ADR offers/00 D7).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OfferRow offer(UUID eventPartnerId, UUID eventId, String artistId, BigDecimal fee, String message) {
        table.limitLockWait();
        accountWriteAccess.requireActive(eventPartnerId);
        UUID artist = artistIdOf(artistId);
        OfferContent content = OfferContent.of(fee, message);
        Event event = eventAccess.load(eventId, eventPartnerId, EventAccess.Operation.OFFER);
        if (!table.lockActiveUser(artist, "ARTIST")) {
            throw new BusinessException(ErrorCode.ARTIST_NOT_FOUND);
        }
        return insertUnlessPairTaken(event, artist, OfferInitiator.EVENT_PARTNER, content);
    }

    private static UUID artistIdOf(String value) {
        if (value == null || !CANONICAL_UUID.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return UUID.fromString(value);
    }

    private OfferRow insertUnlessPairTaken(Event event, UUID artistId, OfferInitiator initiator, OfferContent content) {
        if (table.lockSentOffer(event.getId(), artistId)) {
            throw new BusinessException(ErrorCode.OFFER_ALREADY_EXISTS);
        }
        if (table.hasRejected(event.getId(), artistId, initiator)) {
            throw new BusinessException(ErrorCode.OFFER_REJECTED);
        }
        return table.insert(
                uuidV7Generator.generate(),
                event.getId(),
                event.getEventPartnerId(),
                artistId,
                initiator,
                content.fee(),
                content.message(),
                event.getRevision());
    }

    /**
     * 같은 쌍이 이미 있어 보내기가 실패한 뒤, 새 트랜잭션에서 이유를 다시 읽는다. 진행 중인 섭외 건이 있으면
     * OFFER_ALREADY_EXISTS, 보내는 방향으로 거절된 적이 있으면 OFFER_REJECTED, 둘 다 아니면(그 사이 취소됐으면)
     * OFFER_BUSY다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, readOnly = true)
    public ErrorCode reasonForDuplicate(UUID eventId, UUID artistId, OfferInitiator initiator) {
        if (table.hasSent(eventId, artistId)) {
            return ErrorCode.OFFER_ALREADY_EXISTS;
        }
        return table.hasRejected(eventId, artistId, initiator) ? ErrorCode.OFFER_REJECTED : ErrorCode.OFFER_BUSY;
    }

    /** 보낸 쪽이 취소한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancel(UUID userId, UUID offerId) {
        close(userId, offerId, OfferStatus.CANCELLED);
    }

    /** 받은 쪽이 거절한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reject(UUID userId, UUID offerId) {
        close(userId, offerId, OfferStatus.REJECTED);
    }

    /**
     * 호출자 계정, 상대 계정, 섭외 건 순서로 잠근다(ADR offers/00 D8). 상대가 ACTIVE가 아니거나 행사가 지워졌으면 섭외 건이
     * 없는 것과 같다.
     */
    private void close(UUID callerId, UUID offerId, OfferStatus target) {
        table.limitLockWait();
        accountWriteAccess.requireActive(callerId);
        OfferRow seen = table.findVisibleToParty(offerId, callerId).orElseThrow(OfferService::notFound);
        UUID counterpart = seen.senderId().equals(callerId) ? seen.receiverId() : seen.senderId();
        if (!table.lockActiveUser(counterpart)) {
            throw notFound();
        }
        OfferRow offer = table.lockVisibleToParty(offerId, callerId).orElseThrow(OfferService::notFound);
        UUID allowed = target == OfferStatus.CANCELLED ? offer.senderId() : offer.receiverId();
        if (!allowed.equals(callerId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        if (offer.status() == target) {
            return;
        }
        if (offer.status() != OfferStatus.SENT) {
            throw new BusinessException(ErrorCode.OFFER_ALREADY_CLOSED);
        }
        table.close(offerId, target);
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.OFFER_NOT_FOUND);
    }
}
