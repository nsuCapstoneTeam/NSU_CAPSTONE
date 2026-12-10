package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.event.recommendation.EventRecommendationInputService;
import com.nsu.capstone.recommendation.eligibility.application.EligibilityFilter;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import com.nsu.capstone.trust.profile.application.TrustProfileQueryService;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 응답에 필요한 현재 값을 읽어 {@link RecommendationView}에 넘긴다. 생성, 다시 보기, 즉시 추천이 같이 쓴다. */
@Component
@RequiredArgsConstructor
class RecommendationViews {

    private final EventRecommendationInputService eventInputs;
    private final MusicCatalog catalog;
    private final EligibilityFilter eligibility;
    private final ArtistProfiles artistProfiles;
    private final TrustProfileQueryService trustProfiles;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    /** 여러 번의 읽기가 같은 시점을 보는 읽기 전용 트랜잭션. */
    static TransactionTemplate readOnlySnapshot(PlatformTransactionManager transactions) {
        TransactionTemplate template = new TransactionTemplate(transactions);
        template.setReadOnly(true);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return template;
    }

    /** 현재 값을 한 스냅숏에서 읽는다. 따로 읽으면 어느 시점에도 보여 줄 수 없던 곡이 남을 수 있다. */
    RecommendationView assemble(StoredResult saved, UUID callerId) {
        return readOnlySnapshot(transactions)
                .execute(status -> RecommendationView.of(
                        saved,
                        eventInputs.currentFingerprint(saved.eventId(), callerId),
                        currentFacts(saved.items().stream()
                                .map(item -> item.revision().musicId())
                                .toList())));
    }

    /** 저장하지 않은 순위의 응답 원소(02 §8.3). 현재 값을 한 스냅숏에서 읽고, AI를 기다리는 동안 음원이 바뀐 곡을 뺀다. */
    List<RecommendationView.Item> showNow(Ranking ranking) {
        return readOnlySnapshot(transactions).execute(status -> {
            CurrentFacts now = currentFacts(ranking.musicIds());
            return RecommendationView.shown(ranking.retainActive(now.music()), now);
        });
    }

    /** 곡 하나의 지금 값으로 재생을 판정한다. 트랜잭션을 열지 않고 부르는 쪽의 것에서 읽는다. */
    Optional<PlayableAudio> playable(MusicRevision stored) {
        return RecommendationView.playable(stored, currentFacts(List.of(stored.musicId())));
    }

    private CurrentFacts currentFacts(Collection<UUID> musicIds) {
        Map<UUID, MusicFacts> music = catalog.facts(musicIds);
        Set<UUID> artistIds = music.values().stream().map(MusicFacts::artistId).collect(Collectors.toSet());
        return new CurrentFacts(
                music,
                accountAndCopyrightPassed(music.values()),
                artistProfiles.findByArtistIds(artistIds),
                trustProfiles.findByArtistIds(artistIds),
                clock.instant());
    }

    private Set<UUID> accountAndCopyrightPassed(Collection<MusicFacts> music) {
        return eligibility
                .filterAccountAndCopyright(
                        music.stream().map(MusicFacts::asCandidate).toList())
                .stream()
                .map(MusicCandidate::musicId)
                .collect(Collectors.toSet());
    }
}
