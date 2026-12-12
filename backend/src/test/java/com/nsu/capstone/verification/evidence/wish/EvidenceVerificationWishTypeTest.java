package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.trust.profile.domain.VerificationType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;

class EvidenceVerificationWishTypeTest {

    @Test
    void 희망_종류는_VerificationType_선언_순서를_따르는_세_값이다() {
        List<String> declared =
                Arrays.stream(VerificationType.values()).map(Enum::name).toList();
        List<String> wishable = Arrays.stream(EvidenceVerificationWishType.values())
                .map(Enum::name)
                .toList();

        assertThat(wishable).containsExactly("BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY");
        assertThat(declared).containsSubsequence(wishable);
    }

    @ParameterizedTest
    @ValueSource(strings = {"save", "delete"})
    void 경로_변수_스키마는_허용_값을_나열하지_않고_enum을_가리킨다(String method) throws Exception {
        Parameter verificationType = EvidenceVerificationWishController.class.getMethod(method, Jwt.class, String.class)
                .getParameters()[1];
        Schema schema = verificationType.getAnnotation(Schema.class);

        assertThat(schema.allowableValues()).isEmpty();
        assertThat(schema.implementation()).isEqualTo(EvidenceVerificationWishType.class);
    }

    @Test
    void 요청_검증은_enum_값만_받고_나머지는_INVALID_VERIFICATION_TYPE이다() {
        Set<String> accepted = Arrays.stream(EvidenceVerificationWishType.values())
                .map(Enum::name)
                .collect(Collectors.toSet());

        for (VerificationType type : VerificationType.values()) {
            if (accepted.contains(type.name())) {
                assertThat(EvidenceVerificationWishes.parse(type.name())).isEqualTo(type);
            } else {
                assertInvalid(type.name());
            }
        }
        assertInvalid("business_registration");
        assertInvalid("");
    }

    private static void assertInvalid(String raw) {
        assertThatThrownBy(() -> EvidenceVerificationWishes.parse(raw))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_VERIFICATION_TYPE));
    }

    @Test
    void 목록_응답_항목_스키마는_허용_값을_나열하지_않고_enum을_가리킨다() throws Exception {
        Schema schema = EvidenceVerificationWishListResponse.Item.class
                .getDeclaredField("verificationType")
                .getAnnotation(Schema.class);

        assertThat(schema.allowableValues()).isEmpty();
        assertThat(schema.implementation()).isEqualTo(EvidenceVerificationWishType.class);
    }
}
