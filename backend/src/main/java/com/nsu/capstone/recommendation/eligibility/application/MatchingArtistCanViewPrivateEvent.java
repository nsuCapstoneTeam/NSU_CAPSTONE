package com.nsu.capstone.recommendation.eligibility.application;

import com.nsu.capstone.event.application.CanViewPrivateEvent;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.recommendation.EligibilityInput;
import com.nsu.capstone.recommendation.eligibility.domain.ArtistProfile;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleSlot;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
class MatchingArtistCanViewPrivateEvent implements CanViewPrivateEvent {

    private final IdentityVerifications identityVerifications;
    private final ArtistProfileReader profiles;
    private final ArtistScheduleReader schedules;

    @Override
    public boolean canView(Event event, UUID viewerId) {
        if (!identityVerifications.isVerifiedArtist(viewerId)) {
            return false;
        }
        EligibilityInput input = EligibilityInput.of(event);
        Set<UUID> artistIds = Set.of(viewerId);
        ArtistProfile profile = profiles.findByArtistIds(artistIds).get(viewerId);
        List<ScheduleSlot> slots = schedules
                .findByArtistIds(artistIds, input.start(), input.end())
                .getOrDefault(viewerId, List.of());
        return ArtistConditions.firstFailure(input, profile, slots) == null
                && !Collections.disjoint(event.getGenres(), profile.genres());
    }
}
