package com.nsu.capstone.global.logging;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * 요청 ID의 이름과 값의 주인. 헤더 이름과 MDC 키는 이 모듈 밖에서 쓰지 않는다(ADR logging/00 이름은 Decision 3, 모듈 경계는
 * Decision 8의 S4, 공개 타입은 Decision 10). 모듈 밖에는 지금 요청의 값만
 * {@link #current()}로 내준다(OAuth 결과 화면 리다이렉트, NSU-160).
 */
public final class RequestId {

    /** 서버 협의 017의 헤더 이름 */
    static final String HEADER = "X-Request-Id";

    static final String MDC_KEY = "requestId";

    private RequestId() {}

    static String generate() {
        return UUID.randomUUID().toString();
    }

    /** 지금 스레드가 처리 중인 요청의 ID. 요청 스레드 밖이면 비어 있다. */
    public static Optional<String> current() {
        return Optional.ofNullable(MDC.get(MDC_KEY));
    }
}
