package com.nsu.capstone.global.aiserver;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.client.ClientHttpRequestInterceptor;

/** AI 서버 요청의 서비스 토큰. 토큰 문자열을 밖으로 내주지 않는다(ADR ai_server_auth/00). */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class AiServerAuth {

    private final String serviceToken;

    /** 토큰 없이 도는 단위 테스트용. 운영 설정 클래스는 부르지 않는다. */
    public static AiServerAuth withoutToken() {
        return new AiServerAuth("");
    }

    /** 토큰이 없으면 아무것도 붙이지 않는 인터셉터다. */
    public ClientHttpRequestInterceptor interceptorFor(String baseUrl, String property) {
        return (request, body, execution) -> {
            if (!serviceToken.isEmpty()) {
                request.getHeaders().setBearerAuth(serviceToken);
            }
            return execution.execute(request, body);
        };
    }
}
