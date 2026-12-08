package com.nsu.capstone.global.aiserver;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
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

    @Override
    public String toString() {
        return "AiServerAuth[serviceToken=" + (serviceToken.isEmpty() ? "없음" : "설정됨") + "]";
    }

    /**
     * 토큰이 있으면 주소가 https이거나 이 컴퓨터의 http인지 확인하고, 그 주소와 scheme·host·port가 같은 요청에만 머리글을 붙이는 인터셉터를
     * 준다. 토큰이 없거나 주소가 비어 있으면(등록이 꺼진 환경) 확인하지 않고 아무것도 붙이지 않는다.
     */
    public ClientHttpRequestInterceptor interceptorFor(String baseUrl, String property) {
        if (serviceToken.isEmpty() || baseUrl == null || baseUrl.isBlank()) {
            return (request, body, execution) -> execution.execute(request, body);
        }
        String checked = origin(requireSecure(baseUrl, property));
        return (request, body, execution) -> {
            // 누가 절대 주소로 다른 호스트를 부르면 토큰이 그리로 가지 않게 한다.
            if (checked.equals(origin(request.getURI()))) {
                request.getHeaders().setBearerAuth(serviceToken);
            }
            return execution.execute(request, body);
        };
    }

    private static String origin(URI uri) {
        int port = uri.getPort() != -1 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        return (uri.getScheme() + "://" + uri.getHost() + ":" + port).toLowerCase(Locale.ROOT);
    }

    /** 토큰이 평문으로 나가지 않게 한다. 로컬 개발과 시험용 서버를 위해 이 컴퓨터의 http는 받는다. */
    private static URI requireSecure(String baseUrl, String property) {
        URI uri = parse(baseUrl);
        if (uri != null && uri.getHost() != null) {
            boolean thisComputer = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
            if ("https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme()) && thisComputer)) {
                return uri;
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
