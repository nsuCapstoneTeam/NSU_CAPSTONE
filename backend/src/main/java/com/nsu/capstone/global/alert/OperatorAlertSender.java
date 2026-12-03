package com.nsu.capstone.global.alert;

import java.time.Duration;

/**
 * 운영자에게 평문 알림 한 건을 보내는 포트(ADR operator_alert/00). 중복 제거, 요청 스레드 분리, 재시도는 호출자가 맡는다.
 * 호출자는 본문에 개인정보, 식별자, 비밀 값을 넣지 않는다.
 */
public interface OperatorAlertSender {

    /** 보낼 곳이 설정돼 있으면 {@code true}다. 서버가 도는 동안 바뀌지 않는다. */
    boolean enabled();

    /**
     * 평문 한 건을 보낸다. 호출 스레드를 길어야 {@link #timeout()} 동안 막는다. 여러 스레드가 함께 불러도 된다.
     *
     * <p>받는 쪽이 받았다고 답했을 때만 {@code true}다. 설정 없음, 거절, redirect, 시간 초과, 연결 오류, interrupt는
     * {@code false}이고 예외를 던지지 않는다. interrupt를 받으면 스레드의 interrupt 상태를 다시 켠다. 실패해도 보낼 곳의 주소나 예외
     * 원문을 로그에 남기지 않는다. {@code false}는 전달을 확인하지 못했다는 뜻이라, 시간 초과면 실제로는 전달됐을 수 있다.
     */
    boolean send(String text);

    /** {@link #send} 한 번의 전체 상한이다. 연결부터 응답 본문까지이고 항상 1ms 이상이다. */
    Duration timeout();
}
