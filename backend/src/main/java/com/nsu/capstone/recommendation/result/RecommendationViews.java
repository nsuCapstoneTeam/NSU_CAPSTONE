package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.event.recommendation.EventRecommendationInputService;
import com.nsu.capstone.recommendation.eligibility.application.EligibilityFilter;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import com.nsu.capstone.trust.profile.application.TrustProfileQueryService;
import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 응답에 필요한 현재 값을 읽어 {@link RecommendationView#of}에 넘긴다. 생성과 다시 보기가 같이 쓴다. */
@Component
@RequiredArgsConstructor
class RecommendationViews {

    private final EventRecommendationInputService eventInputs;
    private final MusicCatalog catalog;
    private final EligibilityFilter eligibility;
    private final ArtistProfiles artistProfiles;
    private final TrustProfileQueryService trustProfiles;
    private final Clock clock;

    RecommendationView assemble(StoredResult saved, UUID callerId) {
        Map<UUID, MusicFacts> music = catalog.facts(
                saved.items().stream().map(item -> item.revision().musicId()).toList());
        Set<UUID> artistIds =
                music.values().stream().map(MusicFacts::artistId).collect(Collectors.toSet());
        CurrentFacts now = new CurrentFacts(
                eventInputs.currentFingerprint(saved.eventId(), callerId),
                music,
                accountAndCopyrightPassed(music.values()),
                artistProfiles.findByArtistIds(artistIds),
                trustProfiles.findByArtistIds(artistIds),
                clock.instant());
        return RecommendationView.of(saved, now);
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
