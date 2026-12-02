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
    }

    /**
     * 경로를 붙여 부르므로 scheme, host, port만 받는다.
     *
     * <p>shortcut: http도 받는다, 017 C12(서비스 인증·네트워크)를 정할 때 https를 강제할지 본다.
     */
    private static void requireBaseUrl(String baseUrl) {
        URI uri = parse(baseUrl);
        boolean webScheme = uri != null
                && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        if (!webScheme
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                    "recommendation.ai.base-url은 경로와 쿼리가 없는 http 또는 https 주소여야 한다. 기본값은 없다");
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
