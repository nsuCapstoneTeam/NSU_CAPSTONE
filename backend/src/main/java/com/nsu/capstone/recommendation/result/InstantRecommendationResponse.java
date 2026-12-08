package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.profileimage.ProfileImageUrl;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 검색창 즉시 추천 응답 본문(02 §8.3). 저장하지 않아 추천 ID, 생성 시각, 행사 변경 표시가 없다. */
record InstantRecommendationResponse(List<RecommendationResponse.Item> recommendations) {

    static InstantRecommendationResponse of(
            List<RecommendationView.Item> items, Map<UUID, ProfileImageUrl> profileImages) {
        return new InstantRecommendationResponse(items.stream()
                .map(item -> RecommendationResponse.item(item, profileImages))
                .toList());
    }
}
