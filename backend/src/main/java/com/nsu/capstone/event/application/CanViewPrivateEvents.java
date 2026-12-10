package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.Event;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 행사 찾기 목록의 PRIVATE 일괄 판정(15 §2, ADR event_management/07 결정 6). 행사 하나의 결과는
 * {@link CanViewPrivateEvent#canView}와 같다.
 */
public interface CanViewPrivateEvents {

    /**
     * `candidates`가 주는 PRIVATE 행사 중 `viewerId`가 상세 조회로 볼 수 있는 행사의 id. 실명 본인확인
     * 아티스트가 아니거나 프로필이 없으면 `candidates`를 부르지 않고 빈 집합이다. 판정에 필요한 값의 조회와
     * `candidates`의 예외는 그대로 던진다. 행사 한 건의 판정 예외는 그 행사만 거부한다.
     */
    Set<UUID> visibleAmong(UUID viewerId, Supplier<List<Event>> candidates);
}
