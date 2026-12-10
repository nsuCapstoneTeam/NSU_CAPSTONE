package com.nsu.capstone.recommendation.result;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** AI 곡 검색 설정(`config/recommendation-ai.properties`). 값이 틀려도 오류에 속성 이름만 담는다. */
@ConfigurationProperties("recommendation.ai")
record AiSearchProperties(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        Duration totalTimeout,
        Duration recheckTimeout,
        int resultLimit) {

    AiSearchProperties {
        requireBaseUrl(baseUrl);
        requirePositive(connectTimeout, "recommendation.ai.connect-timeout");
        requirePositive(readTimeout, "recommendation.ai.read-timeout");
        requirePositive(recheckTimeout, "recommendation.ai.recheck-timeout");
        if (totalTimeout == null || totalTimeout.compareTo(connectTimeout.plus(readTimeout)) < 0) {
            throw new IllegalArgumentException("recommendation.ai.total-timeout은 연결 timeout과 읽기 timeout의 합 이상이어야 한다");
        }
        if (resultLimit < 1) {
            throw new IllegalArgumentException("recommendation.ai.result-limit은 1 이상이어야 한다");
        }
    }

    private static void requirePositive(Duration value, String property) {
        if (value == null || !value.isPositive()) {
            throw new IllegalArgumentException(property + "은 0보다 커야 한다");
        }
    }

    /**
     * 경로를 붙여 부르므로 scheme, host, port만 받는다. URI는 범위 밖 포트도 읽으므로 직접 거절한다.
     *
     * <p>http도 받는다. 서비스 토큰이 있을 때의 https 강제는 `AiServerAuth`가 한다(ADR ai_server_auth/00 §6).
     */
    private static void requireBaseUrl(String baseUrl) {
        URI uri = parse(baseUrl);
        boolean webScheme =
                uri != null && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        if (!webScheme
                || uri.getHost() == null
                || uri.getPort() == 0
                || uri.getPort() > 65535
                || uri.getRawUserInfo() != null
                || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                    "recommendation.ai.base-url은 경로와 쿼리가 없는 http 또는 https 주소여야 하고, 포트는 1~65535다. 기본값은 없다");
        }
    }

    private static URI parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return new URI(value);
        } catch (URISyntaxException invalid) {
            // 예외에 주소 값이 들어 있어 원인으로 잇지 않는다.
            return null;
        }
    }
}
