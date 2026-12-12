package com.nsu.capstone.offer.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.repository.OfferRow;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * 섭외 건 쓰기의 입구. 트랜잭션은 {@link OfferService}가 열고 닫으므로, 그 밖에서 DB 오류를 응답으로 옮긴다. 실패한
 * 트랜잭션은 더 읽을 수 없어서, 같은 쌍이 이미 있어 실패한 보내기는 새 트랜잭션에서 이유를 다시 읽는다(ADR offers/00 D4).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfferWrites {

    private static final String SERIALIZATION_FAILURE = "40001";
    private static final String DEADLOCK_DETECTED = "40P01";
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String INSERT_GUARD = "offers_insert_guard";

    private final OfferService offers;

    /** 아티스트가 행사에 지원한다. */
    public OfferRow apply(UUID artistId, UUID eventId, BigDecimal fee, String message) {
        try {
            return offers.apply(artistId, eventId, fee, message);
        } catch (DataAccessException exception) {
            throw translate(exception, eventId, artistId, OfferInitiator.ARTIST);
        }
    }

    /** 등록자가 아티스트에게 섭외 요청을 보낸다. */
    public OfferRow offer(UUID eventPartnerId, UUID eventId, String artistId, BigDecimal fee, String message) {
        try {
            return offers.offer(eventPartnerId, eventId, artistId, fee, message);
        } catch (DataAccessException exception) {
            throw translate(exception, eventId, artistUuid(artistId), OfferInitiator.EVENT_PARTNER);
        }
    }

    /** 대상 아티스트 id를 읽을 수 없으면 null이다. 그 경우는 중복 사유를 다시 읽을 일이 없다. */
    private static UUID artistUuid(String artistId) {
        try {
            return UUID.fromString(artistId);
        } catch (IllegalArgumentException | NullPointerException exception) {
            return null;
        }
    }

    /** 보낸 쪽이 취소한다. */
    public void cancel(UUID userId, UUID offerId) {
        try {
            offers.cancel(userId, offerId);
        } catch (DataAccessException exception) {
            throw translate(exception, null, null, null);
        }
    }

    /** 받은 쪽이 거절한다. */
    public void reject(UUID userId, UUID offerId) {
        try {
            offers.reject(userId, offerId);
        } catch (DataAccessException exception) {
            throw translate(exception, null, null, null);
        }
    }

    /**
     * 겹침으로 끝난 실패(직렬화 실패 40001, 교착 40P01, 잠금 대기 초과 55P03, 삽입 가드 위반)는 503이고, 같은 쌍의 중복(23505)은
     * 그때의 상태로 답한다. 나머지는 그대로 올려 500과 오류 로그로 남긴다. 전역 핸들러는 BusinessException을 기록하지 않으므로 여기서
     * 남긴다. 출연료와 메시지가 로그에 남지 않게 SQLState만 남긴다.
     */
    private RuntimeException translate(
            DataAccessException exception, UUID eventId, UUID artistId, OfferInitiator initiator) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (!(cause instanceof PSQLException postgres)) {
                continue;
            }
            String state = postgres.getSQLState();
            if (SERIALIZATION_FAILURE.equals(state)
                    || DEADLOCK_DETECTED.equals(state)
                    || LOCK_NOT_AVAILABLE.equals(state)
                    || (CHECK_VIOLATION.equals(state) && isInsertGuard(postgres))) {
                return busy(state);
            }
            if (UNIQUE_VIOLATION.equals(state) && eventId != null) {
                ErrorCode reason = offers.reasonForDuplicate(eventId, artistId, initiator);
                return reason == ErrorCode.OFFER_BUSY ? busy(state) : new BusinessException(reason);
            }
        }
        return exception;
    }

    private static boolean isInsertGuard(PSQLException postgres) {
        return postgres.getServerErrorMessage() != null
                && INSERT_GUARD.equals(postgres.getServerErrorMessage().getConstraint());
    }

    private static BusinessException busy(String state) {
        log.warn("섭외 건 쓰기가 다른 쓰기와 겹쳐 처리하지 못했다: SQLState {}", state);
        return new BusinessException(ErrorCode.OFFER_BUSY);
    }
}
