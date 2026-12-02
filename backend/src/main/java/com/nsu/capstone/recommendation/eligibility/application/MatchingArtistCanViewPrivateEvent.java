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
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 등록자가 아닌 사용자는 실명 본인확인 아티스트이고 행사 조건에 맞아야 PRIVATE 행사를 본다(03 행사 API §4,
 * ADR event_management/06). 아티스트 조건은 추천 Eligibility와 같은 {@link ArtistConditions}로 판정한다.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
class MatchingArtistCanViewPrivateEvent implements CanViewPrivateEvent {

    private final IdentityVerifications identityVerifications;
    private final ArtistProfileReader profiles;
    private final ArtistScheduleReader schedules;

    @Override
    public boolean canView(Event event, UUID viewerId) {
        String reason = rejectionReason(event, viewerId);
        if (reason == null) {
            return true;
        }
        // 프로필과 일정 값은 남기지 않는다(ADR logging/00 결정 8). 처음 실패한 조건 이름만 남긴다.
        log.info("PRIVATE 행사 열람을 거부했다: eventId={}, viewerId={}, reason={}", event.getId(), viewerId, reason);
        return false;
    }

    /** 처음 실패한 조건의 이름. 모두 통과하면 null이다. 조회가 적은 순서로 본다(ADR event_management/06 결정 6). */
    private String rejectionReason(Event event, UUID viewerId) {
        if (!identityVerifications.isVerifiedArtist(viewerId)) {
            return "NOT_VERIFIED_ARTIST";
        }
        EligibilityInput input = EligibilityInput.of(event);
        Set<UUID> artistIds = Set.of(viewerId);
        ArtistProfile profile = profiles.findByArtistIds(artistIds).get(viewerId);
        List<ScheduleSlot> slots = schedules
                .findByArtistIds(artistIds, input.start(), input.end())
                .getOrDefault(viewerId, List.of());
        ArtistConditions.Rejection failed = ArtistConditions.firstFailure(input, profile, slots);
        if (failed != null) {
            return failed.name();
        }
        // 장르는 열람에만 보는 조건이다. 프로필 장르가 비면 겹치는 것이 없어 실패한다.
        return Collections.disjoint(event.getGenres(), profile.genres()) ? "GENRE" : null;
    }
}
