package com.nsu.capstone.recommendation.result;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/** 추천 응답 본문(02 §2). */
record RecommendationResponse(
        UUID recommendationId,
        String createdAt,
        boolean isEventChanged,
        int excludedCount,
        List<RecommendationView.Item> recommendations) {

    /** Asia/Seoul, 초 단위, 오프셋 +09:00(00 §4). */
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(ZoneId.of("Asia/Seoul"));

    static RecommendationResponse of(RecommendationView view) {
        return new RecommendationResponse(
                view.recommendationId(), timestamp(view.createdAt()), view.eventChanged(), view.excludedCount(), view.items());
    }

    private static String timestamp(Instant instant) {
        return TIMESTAMP.format(instant);
    }
}
