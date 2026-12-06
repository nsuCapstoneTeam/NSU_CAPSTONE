package com.nsu.capstone.artist.airecommendation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 한 아티스트의 AI 추천 상태(API 13 §3). 켜짐은 지금의 동의가 있다는 뜻이라 따로 두지 않는다.
 *
 * @param consent 지금 유효한 동의. 꺼져 있으면 null이다
 * @param isRecommendationEnabled 판정 뷰가 정한 {@code AI_RECOMMENDATION_ENABLED}
 */
record AiRecommendationState(
        Consent consent,
        boolean isRecommendationEnabled,
        List<NotRecommendableReason> notRecommendableReasons,
        long revision) {

    record Consent(String version, Instant consentedAt) {}

    boolean isConsentedTo(String version) {
        return consent != null && consent.version().equals(version);
    }

    /** 판정이 참이면 이유가 없고 거짓이면 있다. 어긋나면 판정 뷰와 상태 뷰의 정의가 갈라진 것이다. */
    static AiRecommendationState of(
            Consent consent,
            boolean accountActive,
            boolean hasRecommendableMusic,
            boolean recommendationEnabled,
            long revision) {
        List<NotRecommendableReason> reasons = new ArrayList<>();
        if (consent == null) {
            reasons.add(NotRecommendableReason.NOT_TURNED_ON);
        }
        if (!accountActive) {
            reasons.add(NotRecommendableReason.ACCOUNT_NOT_ACTIVE);
        }
        if (!hasRecommendableMusic) {
            reasons.add(NotRecommendableReason.NO_RECOMMENDABLE_MUSIC);
        }
        if (reasons.isEmpty() != recommendationEnabled) {
            throw new IllegalStateException("AI 추천 판정과 이유가 어긋난다: 판정 뷰와 상태 뷰의 정의를 확인한다");
        }
        return new AiRecommendationState(consent, recommendationEnabled, List.copyOf(reasons), revision);
    }
}
