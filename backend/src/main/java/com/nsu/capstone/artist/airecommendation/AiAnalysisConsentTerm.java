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
        this.current = new TermVersion(configuredTerm.substring(0, separator), configuredTerm.substring(separator + 1));
    }

    boolean isCurrent(String requestedVersion) {
        return current.version().equals(requestedVersion);
    }
}
