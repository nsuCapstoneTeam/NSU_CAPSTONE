package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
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
import java.util.function.UnaryOperator;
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
                        tuple(1, first.revision().musicId(), "첫 곡", 91.5, RecommendationView.Availability.AVAILABLE),
                        tuple(
                                2,
                                second.revision().musicId(),
                                "둘째 곡",
                                80.25,
                                RecommendationView.Availability.AVAILABLE));
        RecommendationView.Item item = view.items().get(0);
        UUID artistId = music.get(first.revision().musicId()).artistId();
        assertThat(item.artistId()).isEqualTo(artistId);
        assertThat(item.artistName()).isEqualTo("첫 곡의 아티스트");
        assertThat(item.passedConditions()).isEqualTo(PASSED);
        assertThat(item.trustProfile()).isSameAs(trust.get(artistId));
    }

    @Test
    void dropsSongsThatCanNoLongerBeBookedOrPlayedAndRenumbersTheRest() {
        StoredItem kept = song("남는 곡", 90);
        StoredItem deleted = song("삭제한 곡", 80);
        StoredItem inactive = song("ACTIVE 음원이 없는 곡", 70);
        StoredItem rowGone = song("행이 없는 곡", 60);
        StoredItem blocked = song("계정이나 저작권 조건에서 떨어진 곡", 50);
        StoredItem disabled = song("AI 추천을 끈 아티스트의 곡", 40);
        StoredItem noProfile = song("프로필이 없는 아티스트의 곡", 30);
        StoredItem alsoKept = song("또 남는 곡", 20);
        change(deleted, facts -> copy(facts, true, facts.activeRevision(), true));
        change(inactive, facts -> copy(facts, false, OptionalLong.empty(), true));
        change(disabled, facts -> copy(facts, false, facts.activeRevision(), false));
        profiles.remove(artistOf(noProfile));
        passed.remove(blocked.revision().musicId());
        music.remove(rowGone.revision().musicId());

        RecommendationView view = view();

        assertThat(view.items())
                .extracting(RecommendationView.Item::rank, RecommendationView.Item::musicId)
                .containsExactly(
                        tuple(1, kept.revision().musicId()),
                        tuple(2, alsoKept.revision().musicId()));
        assertThat(view.excludedCount()).isEqualTo(6);
    }

    @Test
    void marksASongWhoseActiveAudioHasChangedAsRevised() {
        StoredItem revised = song("음원을 바꾼 곡", 90);
        change(revised, facts -> copy(facts, false, OptionalLong.of(4), true));

        assertThat(view().items())
                .extracting(RecommendationView.Item::availability)
                .containsExactly(RecommendationView.Availability.MUSIC_REVISED);
    }

    @Test
    void reportsAChangedEventWhenTheFingerprintDiffersOrTheEventIsGone() {
        song("곡", 90);

        assertThat(view(Optional.of(new EventFingerprint("saved"))).eventChanged())
                .isFalse();
        assertThat(view(Optional.of(new EventFingerprint("changed"))).eventChanged())
                .isTrue();
        assertThat(view(Optional.empty()).eventChanged()).isTrue();
    }

    @Test
    void marksAnArtistAsNewForNinetyDaysAfterActivation() {
        StoredItem within = song("90일이 되기 직전", 90);
        StoredItem reached = song("90일이 된 순간", 80);
        activate(within, NOW.minus(Duration.ofDays(90)).plusMillis(1));
        activate(reached, NOW.minus(Duration.ofDays(90)));

        assertThat(view().items())
                .extracting(RecommendationView.Item::newArtist)
                .containsExactly(true, false);
    }

    @Test
    void explainsEachSongBySimilarityAndTheConditionsItActuallyPassed() {
        StoredItem any = song("공연 형태를 가리지 않는 행사의 곡", 90);
        List<EligibilityCondition> withType = new ArrayList<>(PASSED);
        withType.add(EligibilityCondition.PERFORMANCE_TYPE_MATCHED);
        StoredItem typed = song("공연 형태를 지정한 행사의 곡", 80);
        items.set(1, new StoredItem(2, typed.revision(), typed.similarity(), withType));

        List<RecommendationView.Item> shown = view().items();

        assertThat(shown.get(0).reasons())
                .containsExactly(
                        new RecommendationView.Reason(
                                RecommendationView.ReasonItem.MUSIC_SIMILARITY, "요청한 음악 조건과의 음악 유사도를 기준으로 추천한 곡입니다."),
                        new RecommendationView.Reason(
                                RecommendationView.ReasonItem.ELIGIBILITY, "일정·지역·예산 조건을 모두 통과했습니다."));
        assertThat(shown.get(1).reasons())
                .extracting(RecommendationView.Reason::text)
                .contains("일정·지역·예산·공연 형태 조건을 모두 통과했습니다.");
    }

    @Test
    void refusesToBuildAPartialResponseWhenAShownSongHasNoTrustProfile() {
        StoredItem item = song("곡", 90);
        trust.remove(artistOf(item));

        assertThatThrownBy(this::view).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void showsAnUnsavedRankingWithoutSongsNoLongerPassingAccountOrCopyrightAndRanksFromOne() {
        StoredItem first = song("첫 곡", 91.5);
        StoredItem second = song("둘째 곡", 80.25);
        StoredItem third = song("셋째 곡", 70.0);
        passed.remove(first.revision().musicId());
        Ranking ranking = new Ranking("v1", List.of(ranked(first), ranked(second), ranked(third)));

        List<RecommendationView.Item> shown =
                RecommendationView.shown(ranking, new CurrentFacts(music, passed, profiles, trust, NOW));

        assertThat(shown)
                .extracting(
                        RecommendationView.Item::rank,
                        RecommendationView.Item::musicId,
                        RecommendationView.Item::similarity,
                        RecommendationView.Item::availability,
                        RecommendationView.Item::passedConditions)
                .containsExactly(
                        tuple(1, second.revision().musicId(), 80.25, RecommendationView.Availability.AVAILABLE, PASSED),
                        tuple(2, third.revision().musicId(), 70.0, RecommendationView.Availability.AVAILABLE, PASSED));
    }

    private RankedMusic ranked(StoredItem item) {
        MusicRevision revision = item.revision();
        return new RankedMusic(
                new EligibleMusic(
                        revision.musicId(), revision.audioRevision(), artistOf(item), item.passedConditions()),
                item.similarity());
    }

    private RecommendationView view() {
        return view(Optional.of(FINGERPRINT));
    }

    private RecommendationView view(Optional<EventFingerprint> current) {
        StoredResult saved = new StoredResult(
                resultId,
                UUID.randomUUID(),
                CREATED_AT,
                new MusicConditions(null, List.of(Genre.values()[0]), null, null, null),
                FINGERPRINT,
                1,
                List.copyOf(items));
        return RecommendationView.of(saved, current, new CurrentFacts(music, passed, profiles, trust, NOW));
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

    private UUID artistOf(StoredItem item) {
        return music.get(item.revision().musicId()).artistId();
    }

    private void change(StoredItem item, UnaryOperator<MusicFacts> change) {
        music.computeIfPresent(item.revision().musicId(), (id, facts) -> change.apply(facts));
    }

    private static MusicFacts copy(MusicFacts facts, boolean deleted, OptionalLong active, boolean enabled) {
        return new MusicFacts(
                facts.musicId(),
                facts.artistId(),
                facts.title(),
                deleted,
                active,
                facts.rightsBasis(),
                facts.suspended(),
                enabled,
                facts.artistActivatedAt());
    }

    private void activate(StoredItem item, Instant activatedAt) {
        change(item, facts -> facts(facts.musicId(), facts.artistId(), facts.title(), activatedAt));
    }

    private static MusicFacts facts(UUID musicId, UUID artistId, String title, Instant activatedAt) {
        return new MusicFacts(
                musicId, artistId, title, false, OptionalLong.of(3), RightsBasis.DECLARED, false, true, activatedAt);
    }
}
