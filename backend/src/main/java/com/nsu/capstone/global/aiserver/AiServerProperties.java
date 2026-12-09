package com.nsu.capstone.global.aiserver;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * AI 서버 설정(`config/ai-server.properties`, ADR ai_server_auth/00 §5). 빈 토큰은 "없음"이다.
 *
 * <p>끝의 =를 뺀 길이의 하한 96자는 로그에 남는 AI 응답의 글자 값(모두 64자 이하)이 토큰을 담지 못하게 한다.
 */
@ConfigurationProperties("ai-server")
record AiServerProperties(@DefaultValue("") String serviceToken) {

    private static final Pattern B64TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]+=*");

    /** 오류에는 속성 이름만 담는다. 값은 다듬지 않는다. 다듬으면 AI 쪽 값과 달라져 원인을 찾기 어려운 401이 된다. */
    AiServerProperties {
        if (!serviceToken.isEmpty()
                && (serviceToken.replace("=", "").length() < 96
                        || serviceToken.length() > 512
                        || !B64TOKEN.matcher(serviceToken).matches())) {
            throw new IllegalArgumentException(
                    "ai-server.service-token은 끝의 =를 뺀 96자 이상, 전체 512자 이하의 b64token 문자(영문, 숫자, -._~+/, 끝의 =)여야 한다. 앞뒤 공백과 줄바꿈도 안 된다."
                            + " 값은 RECOMMENDATION_AI_SERVICE_TOKEN에서 읽는다");
        }
    }

    @Override
    public String toString() {
        return "AiServerProperties[serviceToken=" + (serviceToken.isEmpty() ? "없음" : "설정됨") + "]";
    }
}
