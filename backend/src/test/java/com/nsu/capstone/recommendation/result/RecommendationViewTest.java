package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RecommendationViewTest {

    private static final Instant NOW = Instant.parse("2026-12-03T03:00:00Z");
    private static final Instant CREATED_AT = NOW.minusSeconds(60);
    private static final EventFingerprint FINGERPRINT = new EventFingerprint("saved");
    private static final List<EligibilityCondition> PASSED = List.of(
            EligibilityCondition.ACCOUNT_ACTIVE,
            EligibilityCondition.COPYRIGHT_SATISFIED,
            EligibilityCondition.SCHEDULE_AVAILABLE,
            EligibilityCondition.REGION_REACHABLE,
            EligibilityCondition.BUDGET_WITHIN_RANGE);

    private final UUID resultId = UUID.randomUUID();
    private final List<StoredItem> items = new ArrayList<>();
    private final Map<UUID, MusicFacts> music = new HashMap<>();
    private final Set<UUID> passed = new HashSet<>();
    private final Map<UUID, SavedArtistProfile> profiles = new HashMap<>();
    private final Map<UUID, TrustProfile> trust = new HashMap<>();

    @Test
    void showsTheStoredRankingWithCurrentSongAndArtistValues() {
        StoredItem first = song("첫 곡", 91.5);
        StoredItem second = song("둘째 곡", 80.25);

        RecommendationView view = view();

        assertThat(view.recommendationId()).isEqualTo(resultId);
        assertThat(view.createdAt()).isEqualTo(CREATED_AT);
        assertThat(view.eventChanged()).isFalse();
        assertThat(view.excludedCount()).isZero();
        assertThat(view.items())
                .extracting(
                        RecommendationView.Item::rank,
                        RecommendationView.Item::musicId,
                        RecommendationView.Item::title,
                        RecommendationView.Item::similarity,
                        RecommendationView.Item::availability)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                1, first.revision().musicId(), "첫 곡", 91.5, RecommendationView.Availability.AVAILABLE),
                        org.assertj.core.groups.Tuple.tuple(
                                2, second.revision().musicId(), "둘째 곡", 80.25, RecommendationView.Availability.AVAILABLE));
        RecommendationView.Item item = view.items().get(0);
        UUID artistId = music.get(first.revision().musicId()).artistId();
        assertThat(item.artistId()).isEqualTo(artistId);
        assertThat(item.artistName()).isEqualTo("첫 곡의 아티스트");
        assertThat(item.passedConditions()).isEqualTo(PASSED);
        assertThat(item.trustProfile()).isSameAs(trust.get(artistId));
    }

    private RecommendationView view() {
        StoredResult saved = new StoredResult(
                resultId,
                UUID.randomUUID(),
                CREATED_AT,
                new MusicConditions(null, List.of(Genre.values()[0]), null, null, null),
                FINGERPRINT,
                1,
                List.copyOf(items));
        return RecommendationView.of(
                saved, new CurrentFacts(Optional.of(FINGERPRINT), music, passed, profiles, trust, NOW));
    }

    /** 저장한 곡 하나와, 지금도 그대로 보여 줄 수 있는 현재 값을 만든다. */
    private StoredItem song(String title, double similarity) {
        UUID musicId = UUID.randomUUID();
        UUID artistId = UUID.randomUUID();
        StoredItem item = new StoredItem(items.size() + 1, new MusicRevision(musicId, 3), similarity, PASSED);
        items.add(item);
        music.put(musicId, facts(musicId, artistId, title, NOW.minus(Duration.ofDays(365))));
        passed.add(musicId);
        profiles.put(
                artistId,
                new SavedArtistProfile(title + "의 아티스트", null, Set.of(), Set.of(), Set.of(), null, Instant.EPOCH));
        trust.put(artistId, new TrustProfile(artistId, "v1", List.of(), null, null, List.of(), null));
        return item;
    }

    private static MusicFacts facts(UUID musicId, UUID artistId, String title, Instant activatedAt) {
        return new MusicFacts(
                musicId, artistId, title, false, OptionalLong.of(3), RightsBasis.DECLARED, false, true, activatedAt);
    }
}
