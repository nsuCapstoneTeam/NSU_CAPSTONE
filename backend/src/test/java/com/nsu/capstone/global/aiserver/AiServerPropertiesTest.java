package com.nsu.capstone.global.aiserver;

import static com.nsu.capstone.global.aiserver.AiServerFixtures.BASE64URL_TOKEN;
import static com.nsu.capstone.global.aiserver.AiServerFixtures.HEX_TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class AiServerPropertiesTest {

    private static final String MESSAGE =
            "ai-server.service-token은 끝의 =를 뺀 96자 이상, 전체 512자 이하의 b64token 문자(영문, 숫자, -._~+/, 끝의 =)여야 한다. 앞뒤 공백과 줄바꿈도 안 된다."
                    + " 값은 RECOMMENDATION_AI_SERVICE_TOKEN에서 읽는다";

    static Stream<String> invalidTokens() {
        return Stream.of(
                HEX_TOKEN.substring(1),
                HEX_TOKEN.substring(0, 64) + "=".repeat(32),
                "a".repeat(513),
                HEX_TOKEN + "!",
                HEX_TOKEN + " " + HEX_TOKEN,
                HEX_TOKEN + "=a",
                " " + HEX_TOKEN,
                HEX_TOKEN + " ",
                HEX_TOKEN + "\n",
                "   ",
                "\n");
    }

    @ParameterizedTest
    @MethodSource("invalidTokens")
    void 형식이_틀린_토큰은_값_없는_메시지로_거절한다(String token) {
        assertThatThrownBy(() -> new AiServerProperties(token))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(MESSAGE)
                .hasNoCause();
    }

    static Stream<String> validTokens() {
        return Stream.of("", HEX_TOKEN, BASE64URL_TOKEN, "a".repeat(512), "aB3._~+/-".repeat(11) + "==");
    }

    @ParameterizedTest
    @MethodSource("validTokens")
    void 빈_값과_96자에서_512자의_b64token은_받는다(String token) {
        assertThatCode(() -> new AiServerProperties(token)).doesNotThrowAnyException();
    }

    @Test
    void 설정과_인증_객체의_문자열에는_토큰_대신_설정_여부만_있다() {
        assertThat(new AiServerProperties(HEX_TOKEN)).hasToString("AiServerProperties[serviceToken=설정됨]");
        assertThat(new AiServerProperties("")).hasToString("AiServerProperties[serviceToken=없음]");
        assertThat(new AiServerAuth(BASE64URL_TOKEN)).hasToString("AiServerAuth[serviceToken=설정됨]");
        assertThat(AiServerAuth.withoutToken()).hasToString("AiServerAuth[serviceToken=없음]");
    }
}
