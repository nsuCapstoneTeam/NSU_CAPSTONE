package com.nsu.capstone.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** 키 형식은 `nsuadm_` + base64url 43자다(계약 12 §1.2). */
class AdminKeyDigestTest {

    private static final String BODY = "Ab0-_".repeat(8) + "xyz";

    @Test
    void 형식에_맞는_키는_32바이트_해시다() {
        assertThat(AdminKeyDigest.digestOf("nsuadm_" + BODY))
                .hasValueSatisfying(digest -> assertThat(digest).hasSize(32));
    }

    static Stream<String> malformed() {
        return Stream.of(
                "",
                "nsuadm_",
                "nsuadm_" + BODY.substring(1),
                "nsuadm_" + BODY + "A",
                "NSUADM_" + BODY,
                BODY,
                "nsuadm_" + BODY.substring(1) + "=",
                "nsuadm_" + BODY.substring(1) + "+",
                "nsuadm_" + BODY + "\n",
                "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2ln");
    }

    @ParameterizedTest
    @MethodSource("malformed")
    void 형식_밖_값은_해시를_만들지_않는다(String presented) {
        assertThat(AdminKeyDigest.digestOf(presented)).isEmpty();
    }
}
