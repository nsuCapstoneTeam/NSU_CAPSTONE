package com.nsu.capstone.global.aiserver;

import java.net.URI;
import java.net.URISyntaxException;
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

    /**
     * 토큰이 있으면 주소가 https이거나 이 컴퓨터의 http인지 확인하고 머리글 인터셉터를 준다. 빈 주소는 등록이 꺼진 환경이라 확인하지 않는다.
     * 토큰이 없으면 아무것도 붙이지 않는 인터셉터다.
     */
    public ClientHttpRequestInterceptor interceptorFor(String baseUrl, String property) {
        if (!serviceToken.isEmpty() && baseUrl != null && !baseUrl.isBlank()) {
            requireSecure(baseUrl, property);
        }
        return (request, body, execution) -> {
            if (!serviceToken.isEmpty()) {
                request.getHeaders().setBearerAuth(serviceToken);
            }
            return execution.execute(request, body);
        };
    }

    /** 토큰이 평문으로 나가지 않게 한다. 로컬 개발과 시험용 서버를 위해 이 컴퓨터의 http는 받는다. */
    private static void requireSecure(String baseUrl, String property) {
        URI uri = parse(baseUrl);
        if (uri != null && uri.getHost() != null) {
            boolean thisComputer = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
            if ("https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme()) && thisComputer)) {
                return;
            }
        }
        throw new IllegalStateException(
                property + "은 AI 서버 서비스 토큰이 있으면 https 주소이거나 이 컴퓨터(127.0.0.1, localhost)의 http 주소여야 한다");
    }

    private static URI parse(String value) {
        try {
            return new URI(value);
        } catch (URISyntaxException invalid) {
            // 예외에 주소 값이 들어 있어 원인으로 잇지 않는다.
            return null;
        }
    }
}
