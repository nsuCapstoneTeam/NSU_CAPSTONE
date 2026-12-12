package com.nsu.capstone.event.application;

import java.util.UUID;

/**
 * 행사에 보이는 섭외 건이 있는지 묻는 입구(ADR offers/00 결정 8). 구현은 섭외 모듈이 한다. 행사 모듈은 섭외 모듈을
 * 참조하지 않는다.
 */
public interface HasOffers {

    /**
     * 그 행사에 아티스트가 {@code ACTIVE}인 섭외 건이 있으면 true다. 있으면 그 아티스트 계정 행을 잠가, 이 트랜잭션이
     * 끝나기 전에 계정 상태가 바뀌어 판정이 뒤집히지 않게 한다. 트랜잭션 안에서만 부른다.
     */
    boolean exists(UUID eventId);
}
