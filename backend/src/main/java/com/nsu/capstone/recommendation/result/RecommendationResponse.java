package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 추천 응답 본문(02 §2). */
record RecommendationResponse(
        UUID recommendationId,
        String createdAt,
        boolean isEventChanged,
        int excludedCount,
        boolean isPlaybackEnabled,
        List<Item> recommendations) {

    /** Asia/Seoul, 초 단위, 오프셋 +09:00(00 §4). */
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(ZoneId.of("Asia/Seoul"));

    record Item(
            int rank,
            UUID musicId,
            Music music,
            UUID artistId,
            Artist artist,
            boolean isNewArtist,
            RecommendationView.Availability availability,
            Matching matching,
            Eligibility eligibility,
            TrustProfile trustProfile) {}

    record Music(String title) {}

    record Artist(String name, String profileImageUrl) {}

    record Matching(long musicSimilarity, Map<String, Object> details, List<RecommendationView.Reason> reasons) {}

    record Eligibility(List<EligibilityCondition> passedConditions) {}

    static RecommendationResponse of(RecommendationView view, boolean isPlaybackEnabled) {
        return new RecommendationResponse(
                view.recommendationId(),
                timestamp(view.createdAt()),
                view.eventChanged(),
                view.excludedCount(),
                isPlaybackEnabled,
                view.items().stream().map(RecommendationResponse::item).toList());
    }

    /** 유사도는 여기서만 정수로 반올림한다(02 §2.4). 프로필 이미지는 저장소가 아직 없어 늘 null이다. */
    static Item item(RecommendationView.Item item) {
        return new Item(
                item.rank(),
                item.musicId(),
                new Music(item.title()),
                item.artistId(),
                new Artist(item.artistName(), null),
                item.newArtist(),
                item.availability(),
                new Matching(Math.round(item.similarity()), Map.of(), item.reasons()),
                new Eligibility(item.passedConditions()),
                item.trustProfile());
    }

    private static String timestamp(Instant instant) {
        return TIMESTAMP.format(instant);
    }
}
