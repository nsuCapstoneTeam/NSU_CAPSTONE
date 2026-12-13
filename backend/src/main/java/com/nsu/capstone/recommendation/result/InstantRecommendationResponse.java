package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.profileimage.ProfileImageUrl;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * 검색창 즉시 추천 응답 본문(02 §8.3). 저장하지 않아 추천 ID, 생성 시각, 행사 변경 표시가 없다. 원소는 §2.1의 칸에 재생 표를 더한
 * 것이다.
 */
record InstantRecommendationResponse(boolean isPlaybackEnabled, List<Item> recommendations) {

    @Schema(name = "InstantRecommendationItem")
    record Item(
            int rank,
            UUID musicId,
            RecommendationResponse.Music music,
            UUID artistId,
            RecommendationResponse.Artist artist,
            boolean isNewArtist,
            RecommendationView.Availability availability,
            RecommendationResponse.Matching matching,
            RecommendationResponse.Eligibility eligibility,
            TrustProfile trustProfile,
            @Schema(types = {"string", "null"}) @Nullable String playbackToken) {

        /** 응답 객체가 로그에 찍혀도 재생 표는 남지 않게 한다. */
        @Override
        public String toString() {
            return "Item[rank=" + rank + ", musicId=" + musicId + ", playbackToken="
                    + (playbackToken == null ? "없음" : "가림") + "]";
        }
    }

    static InstantRecommendationResponse of(InstantResult result, Map<UUID, ProfileImageUrl> profileImages) {
        return new InstantRecommendationResponse(
                result.isPlaybackEnabled(),
                result.items().stream().map(item -> item(item, profileImages)).toList());
    }

    private static Item item(InstantResult.Item shown, Map<UUID, ProfileImageUrl> profileImages) {
        RecommendationResponse.Item base = RecommendationResponse.item(shown.item(), profileImages);
        return new Item(
                base.rank(),
                base.musicId(),
                base.music(),
                base.artistId(),
                base.artist(),
                base.isNewArtist(),
                base.availability(),
                base.matching(),
                base.eligibility(),
                base.trustProfile(),
                shown.playbackToken());
    }
}
