package com.nsu.capstone.offer.application;

import com.nsu.capstone.event.application.HasOffers;
import com.nsu.capstone.offer.repository.OfferTable;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 행사 삭제가 묻는 {@link HasOffers}의 구현. 정지된 아티스트의 섭외 건은 보이지 않으므로 세지 않는다. */
@Component
@RequiredArgsConstructor
class OfferEventGuard implements HasOffers {

    private final OfferTable table;

    @Override
    public boolean exists(UUID eventId) {
        return table.lockActiveArtistsOf(eventId);
    }
}
