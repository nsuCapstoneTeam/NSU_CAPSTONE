package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 응답 도메인. 유사도는 반올림 전 값이다. JSON 모양은 RecommendationResponse가 만든다. */
record RecommendationView(
        UUID recommendationId, Instant createdAt, boolean eventChanged, int excludedCount, List<Item> items) {

    record Item(
            int rank,
            UUID musicId,
            String title,
            UUID artistId,
            String artistName,
            boolean newArtist,
            Availability availability,
            double similarity,
            List<Reason> reasons,
            List<EligibilityCondition> passedConditions,
            TrustProfile trustProfile) {}

    record Reason(ReasonItem item, String text) {}

    enum ReasonItem {
        MUSIC_SIMILARITY,
        ELIGIBILITY
    }

    enum Availability {
        AVAILABLE,
        MUSIC_REVISED
    }

    /** 저장 결과에 현재 값을 입힌다(02 §4). */
    static RecommendationView of(StoredResult saved, CurrentFacts now) {
        List<Item> items = new ArrayList<>();
        for (StoredItem stored : saved.items()) {
            items.add(item(items.size() + 1, stored, now));
        }
        return new RecommendationView(saved.id(), saved.createdAt(), false, 0, List.copyOf(items));
    }

    private static Item item(int rank, StoredItem stored, CurrentFacts now) {
        MusicFacts music = now.music().get(stored.revision().musicId());
        return new Item(
                rank,
                music.musicId(),
                music.title(),
                music.artistId(),
                now.profiles().get(music.artistId()).name(),
                false,
                Availability.AVAILABLE,
                stored.similarity(),
                List.of(),
                stored.passedConditions(),
                now.trust().get(music.artistId()));
    }
}
