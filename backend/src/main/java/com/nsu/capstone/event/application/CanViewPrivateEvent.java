package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.Event;
import java.util.UUID;

/**
 * 등록자가 아닌 사용자가 PRIVATE 행사를 볼 수 있는지(SSOT EVT-044, 03 행사 API §4, ADR event_management/06).
 *
 * <p>{@link EventAccess}가 상세 조회에서 등록자가 아닌 사람의 PRIVATE 행사일 때만 부른다. 구현은 읽기만 하고,
 * 조건 하나라도 맞지 않으면 거짓을 돌려준다. 조회에 실패하면 예외를 그대로 던진다. 부르는 쪽이 거부(404)로
 * 처리한다.
 */
public interface CanViewPrivateEvent {

    boolean canView(Event event, UUID viewerId);
}
