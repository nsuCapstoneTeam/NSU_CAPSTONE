package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 응답 시점의 곡·아티스트의 현재 값. music과 accountAndCopyrightPassed의 키는 musicId, profiles와 trust의 키는 artistId다.
 */
record CurrentFacts(
        Map<UUID, MusicFacts> music,
        Set<UUID> accountAndCopyrightPassed,
        Map<UUID, SavedArtistProfile> profiles,
        Map<UUID, TrustProfile> trust,
        Instant now) {}
