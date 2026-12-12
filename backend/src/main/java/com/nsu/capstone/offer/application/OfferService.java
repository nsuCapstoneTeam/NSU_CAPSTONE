package com.nsu.capstone.offer.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.offer.domain.OfferStatus;
import com.nsu.capstone.offer.repository.OfferRow;
import com.nsu.capstone.offer.repository.OfferTable;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 지원·섭외 요청의 보내기, 취소, 거절(계약 22 §2, §4, ADR offers/00). */
@Service
@RequiredArgsConstructor
public class OfferService {

    private final OfferTable table;
    private final AccountWriteAccess accountWriteAccess;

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
