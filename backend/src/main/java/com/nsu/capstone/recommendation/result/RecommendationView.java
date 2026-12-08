package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 응답 도메인. 유사도는 반올림 전 값이다. JSON 모양은 RecommendationResponse가 만든다. */
record RecommendationView(
        UUID recommendationId, Instant createdAt, boolean eventChanged, int excludedCount, List<Item> items) {

    private static final Duration NEW_ARTIST_PERIOD = Duration.ofDays(90);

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

    /** 저장 결과에 현재 값을 입힌다(02 §4). currentFingerprint는 행사가 삭제됐으면 비어 있다. */
    static RecommendationView of(StoredResult saved, Optional<EventFingerprint> currentFingerprint, CurrentFacts now) {
        List<Item> items = new ArrayList<>();
        for (StoredItem stored : saved.items()) {
            if (isShowable(stored.revision().musicId(), now)) {
                items.add(
                        item(items.size() + 1, stored.revision(), stored.similarity(), stored.passedConditions(), now));
            }
        }
        int excludedCount = saved.items().size() - items.size();
        // 삭제된 행사는 현재 지문이 없어 바뀐 것으로 본다.
        boolean eventChanged = !currentFingerprint.equals(Optional.of(saved.fingerprint()));
        return new RecommendationView(saved.id(), saved.createdAt(), eventChanged, excludedCount, List.copyOf(items));
    }

    /** 저장하지 않은 순위에 현재 값을 입힌다(02 §8.3). 보여 줄 수 없게 된 곡을 빼고 rank를 1부터 다시 매긴다. */
    static List<Item> shown(Ranking ranking, CurrentFacts now) {
        List<Item> items = new ArrayList<>();
        for (RankedMusic ranked : ranking.entries()) {
            if (isShowable(ranked.music().musicId(), now)) {
                items.add(item(
                        items.size() + 1,
                        ranked.revision(),
                        ranked.similarity(),
                        ranked.music().passedConditions(),
                        now));
            }
        }
        return List.copyOf(items);
    }

    /** 저장한 곡 하나를 지금 들려줄 수 있는지 판정한다(ADR recommendation_generation/03 D6). */
    static Optional<PlayableAudio> playable(MusicRevision stored, CurrentFacts now) {
        if (!isShowable(stored.musicId(), now)) {
            return Optional.empty();
        }
        MusicFacts music = now.music().get(stored.musicId());
        MusicRevision current =
                new MusicRevision(music.musicId(), music.activeRevision().getAsLong());
        return Optional.of(new PlayableAudio(music.artistId(), stored, current, availability(stored, music)));
    }

    /** 섭외하거나 들을 수 있는 곡만 남긴다(02 §4.2). 계정과 저작권 조건은 EligibilityFilter가 판정해 넘긴다. */
    private static boolean isShowable(UUID musicId, CurrentFacts now) {
        MusicFacts music = now.music().get(musicId);
        return music != null
                && !music.deleted()
                && music.activeRevision().isPresent()
                && music.artistRecommendationEnabled()
                && now.accountAndCopyrightPassed().contains(musicId)
                && now.profiles().containsKey(music.artistId());
    }

    private static Availability availability(MusicRevision stored, MusicFacts music) {
        return music.activeRevision().getAsLong() == stored.audioRevision()
                ? Availability.AVAILABLE
                : Availability.MUSIC_REVISED;
    }

    /** 매칭 성사 0건이고 활성화 90일 전이다(02 §3). Offer 도메인이 없는 MVP에서는 모두 0건이다. */
    private static boolean isNewArtist(MusicFacts music, Instant now) {
        return now.isBefore(music.artistActivatedAt().plus(NEW_ARTIST_PERIOD));
    }

    private static Item item(
            int rank,
            MusicRevision revision,
            double similarity,
            List<EligibilityCondition> passedConditions,
            CurrentFacts now) {
        MusicFacts music = now.music().get(revision.musicId());
        TrustProfile trust = now.trust().get(music.artistId());
        if (trust == null) {
            throw new IllegalStateException("Trust Profile이 없는 아티스트의 곡이 있다: artistId " + music.artistId());
        }
        return new Item(
                rank,
                music.musicId(),
                music.title(),
                music.artistId(),
                now.profiles().get(music.artistId()).name(),
                isNewArtist(music, now.now()),
                availability(revision, music),
                similarity,
                ReasonTemplates.reasons(passedConditions),
                passedConditions,
                trust);
    }
}
