package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.repository.EventRepository;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 행사 id 묶음에 대한 PRIVATE 열람 판정(ADR offers/00 결정 11). 다른 모듈이 {@code Event} 엔티티를 받지 않고
 * {@link CanViewPrivateEvents}를 쓰게 하는 입구다. 판정은 상세 조회와 같다.
 */
@Component
@RequiredArgsConstructor
public class PrivateEventVisibility {

    private final EventRepository events;
    private final CanViewPrivateEvents canViewPrivateEvents;

    /** {@code eventIds} 중 PRIVATE 행사이고 {@code viewerId}가 상세 조회로 볼 수 있는 행사의 id. */
    public Set<UUID> visibleAmong(UUID viewerId, Collection<UUID> eventIds) {
        if (eventIds.isEmpty()) {
            return Set.of();
        }
        return canViewPrivateEvents.visibleAmong(
                viewerId,
                () -> events.findAllById(eventIds).stream()
                        .filter(event -> event.getVisibility() == Visibility.PRIVATE)
                        .toList());
    }
}
