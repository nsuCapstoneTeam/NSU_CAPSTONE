package com.nsu.capstone.recommendation.result;

import java.util.List;
import java.util.Map;

/** 검색창 즉시 추천 응답 본문(02 §8.3). 저장하지 않아 추천 ID, 생성 시각, 행사 변경 표시가 없다. */
record InstantRecommendationResponse(List<RecommendationResponse.Item> recommendations) {

    static InstantRecommendationResponse of(List<RecommendationView.Item> items) {
        return new InstantRecommendationResponse(
                items.stream().map(item -> RecommendationResponse.item(item, Map.of())).toList());
    }
}
