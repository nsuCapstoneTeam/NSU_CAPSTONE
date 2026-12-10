package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AiAnalysisConsentTermTest {

    /** 잘못 적은 설정은 아무도 켤 수 없는 서버를 만들므로 기동할 때 어느 설정인지 알리며 거절한다. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "ai-analysis",
                "ai-analysis:",
                ":v1",
                "ai-analysis:v1 ",
                "ai-analysis:v1234567890123456789012345678901234567890123456789012345678901234"
            })
    void rejectsAMisconfiguredTermAtStartup(String configuredTerm) {
        assertThatThrownBy(() -> new AiAnalysisConsentTerm(configuredTerm))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ai-recommendation.consent-term");
    }
}
