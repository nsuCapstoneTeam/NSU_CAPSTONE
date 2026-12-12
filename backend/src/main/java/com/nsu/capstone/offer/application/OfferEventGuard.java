package com.nsu.capstone.offer.application;

import com.nsu.capstone.event.application.HasOffers;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.offer.repository.OfferTable;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * 행사 삭제가 묻는 {@link HasOffers}의 구현. 정지된 아티스트의 섭외 건은 보이지 않으므로 세지 않는다. 아티스트 계정 잠금을
 * 3초 넘게 기다리면 삭제는 {@code 503 OFFER_BUSY}로 끝나고 행사는 그대로 남는다(ADR offers/00 D17).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class OfferEventGuard implements HasOffers {

    private static final Set<String> OVERLAP_STATES = Set.of("40P01", "55P03");

    private final OfferTable table;

    @Override
    public boolean exists(UUID eventId) {
        try {
            return table.hasVisibleOffers(eventId);
        } catch (DataAccessException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof PSQLException postgres && OVERLAP_STATES.contains(postgres.getSQLState())) {
                    log.warn("행사 삭제가 아티스트 계정 잠금과 겹쳐 처리하지 못했다: SQLState {}", postgres.getSQLState());
                    throw new BusinessException(ErrorCode.OFFER_BUSY);
                }
            }
            throw exception;
        }
    }
}
