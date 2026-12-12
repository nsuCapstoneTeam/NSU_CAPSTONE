package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.trust.profile.domain.VerificationType;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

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
}
