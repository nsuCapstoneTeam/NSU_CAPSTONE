package com.nsu.capstone.artist.airecommendation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 상태 조회와 켜기의 응답(API 13 §3). */
record AiRecommendationResponse(
        boolean isTurnedOn,
        @Schema(types = {"object", "null"}) Consent consent,
        boolean isRecommendationEnabled,
        List<NotRecommendableReason> notRecommendableReasons,
        long revision) {

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(ZoneId.of("Asia/Seoul"));

    record Consent(String version, String consentedAt) {}

    static AiRecommendationResponse of(AiRecommendationState state) {
        AiRecommendationState.Consent consent = state.consent();
        return new AiRecommendationResponse(
                consent != null,
                consent == null ? null : new Consent(consent.version(), TIMESTAMP.format(consent.consentedAt())),
                state.isRecommendationEnabled(),
                state.notRecommendableReasons(),
                state.revision());
    }
}
