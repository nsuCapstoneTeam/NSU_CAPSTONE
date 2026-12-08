package com.nsu.capstone.recommendation.eligibility.application;

import com.nsu.capstone.event.application.CanViewPrivateEvent;
import com.nsu.capstone.event.application.CanViewPrivateEvents;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.recommendation.EligibilityInput;
import com.nsu.capstone.recommendation.eligibility.domain.ArtistProfile;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleSlot;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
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
class MatchingArtistCanViewPrivateEvent implements CanViewPrivateEvent, CanViewPrivateEvents {

    private static final int MANY_CANDIDATES = 1_000;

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

    @Override
    public Set<UUID> visibleAmong(UUID viewerId, Supplier<List<Event>> candidates) {
        if (!identityVerifications.isVerifiedArtist(viewerId)) {
            return Set.of();
        }
        ArtistProfile profile = profiles.findByArtistIds(Set.of(viewerId)).get(viewerId);
        if (profile == null) {
            return Set.of();
        }
        List<Event> events = candidates.get();
        // shortcut: 후보를 모두 읽어 메모리에서 판정한다, 이 WARN이 보이면 판정을 SQL로 옮기고 03 §4 예시 표로 대조한다
        if (events.size() > MANY_CANDIDATES) {
            log.warn("PRIVATE 행사 목록 판정 후보가 많다: candidates={}", events.size());
        }
        List<ScheduleSlot> slots = schedules.findTouchingAny(viewerId, events);
        return events.stream()
                .filter(event -> isViewable(event, viewerId, profile, slots))
                .map(Event::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** 상세 조회가 이 행사로 읽는 것과 같은 일정만 남겨 판정한다. 판정이 예외면 그 행사만 거부한다. */
    private boolean isViewable(Event event, UUID viewerId, ArtistProfile profile, List<ScheduleSlot> slots) {
        try {
            EligibilityInput input = EligibilityInput.of(event);
            List<ScheduleSlot> touching =
                    slots.stream().filter(slot -> touches(slot, input)).toList();
            return rejection(input, event, profile, touching) == null;
        } catch (RuntimeException e) {
            log.error("PRIVATE 행사 목록 판정에 실패해 그 행사를 뺐다: eventId={}, viewerId={}", event.getId(), viewerId, e);
            return false;
        }
    }

    /** 일정 조회 SQL({@code start_at <= 끝 AND end_at >= 시작})과 같은 조건이다. */
    private static boolean touches(ScheduleSlot slot, EligibilityInput input) {
        return !slot.start().isAfter(input.end()) && !slot.end().isBefore(input.start());
    }

    /** 처음 실패한 조건의 이름. 모두 통과하면 null이다. 조회가 적은 순서로 본다(ADR event_management/06 결정 6). */
    private String rejectionReason(Event event, UUID viewerId) {
        if (!identityVerifications.isVerifiedArtist(viewerId)) {
            return "NOT_VERIFIED_ARTIST";
        }
        EligibilityInput input = EligibilityInput.of(event);
        Set<UUID> artistIds = Set.of(viewerId);
        ArtistProfile profile = profiles.findByArtistIds(artistIds).get(viewerId);
        List<ScheduleSlot> slots =
                schedules.findByArtistIds(artistIds, input.start(), input.end()).getOrDefault(viewerId, List.of());
        return rejection(input, event, profile, slots);
    }

    /** 상세와 목록이 함께 쓰는 행사 한 건의 판정. 처음 실패한 조건의 이름이고, 모두 통과하면 null이다. */
    private static String rejection(
            EligibilityInput input, Event event, ArtistProfile profile, List<ScheduleSlot> slots) {
        ArtistConditions.Rejection failed = ArtistConditions.firstFailure(input, profile, slots);
        if (failed != null) {
            return failed.name();
        }
        // 장르는 열람에만 보는 조건이다. 프로필 장르가 비면 겹치는 것이 없어 실패한다.
        return Collections.disjoint(event.getGenres(), profile.genres()) ? "GENRE" : null;
    }
}
