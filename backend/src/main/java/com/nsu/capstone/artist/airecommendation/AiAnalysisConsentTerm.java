package com.nsu.capstone.artist.airecommendation;

import com.nsu.capstone.identity.verification.terms.TermVersion;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 지금 받는 AI 분석 동의 문구(ADR ai_recommendation_optin/00 부록 A). */
@Component
class AiAnalysisConsentTerm {

    private final TermVersion current;

    AiAnalysisConsentTerm(@Value("${ai-recommendation.consent-term}") String configuredTerm) {
        int separator = configuredTerm.lastIndexOf(':');
        String version = configuredTerm.substring(separator + 1);
        // 요청의 버전과 글자 그대로 비교하므로, 공백이 섞이거나 요청 상한보다 긴 버전은 아무도 켤 수 없게 만든다
        if (separator <= 0
                || version.isEmpty()
                || !version.equals(version.strip())
                || version.length() > AiRecommendationRequest.MAX_VERSION_LENGTH) {
            throw new IllegalArgumentException(
                    "ai-recommendation.consent-term은 <문구 ID>:<버전> 형식이고 버전은 공백 없이 %d자 이하여야 한다: '%s'"
                            .formatted(AiRecommendationRequest.MAX_VERSION_LENGTH, configuredTerm));
        }
        this.current = new TermVersion(configuredTerm.substring(0, separator), version);
    }

    boolean isCurrent(String requestedVersion) {
        return current.version().equals(requestedVersion);
    }
}
