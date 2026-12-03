package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 응답 시점의 현재 값. eventFingerprint는 행사가 삭제됐으면 비어 있다. music과 accountAndCopyrightPassed의 키는 musicId,
 * profiles와 trust의 키는 artistId다.
 */
record CurrentFacts(
        Optional<EventFingerprint> eventFingerprint,
        Map<UUID, MusicFacts> music,
        Set<UUID> accountAndCopyrightPassed,
        Map<UUID, SavedArtistProfile> profiles,
        Map<UUID, TrustProfile> trust,
        Instant now) {}
