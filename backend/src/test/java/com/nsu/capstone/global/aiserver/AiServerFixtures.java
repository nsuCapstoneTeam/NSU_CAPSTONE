package com.nsu.capstone.global.aiserver;

/** 서비스 토큰 테스트의 가짜 값과 운영 설정 클래스. 가짜 값은 형식 검사를 통과하는 두 모양이다(ADR ai_server_auth/00 §8). */
public final class AiServerFixtures {

    /** 소문자 16진수 96자. {@code openssl rand -hex 48}의 모양이다. */
    public static final String HEX_TOKEN = "deadbeef0123456789abcdef".repeat(4);

    /** 대소문자가 섞인 base64url 96자 */
    public static final String BASE64URL_TOKEN = "FakeServiceToken-QwErTy_".repeat(4);

    private AiServerFixtures() {}

    public static Class<?> config() {
        return AiServerConfig.class;
    }
}
