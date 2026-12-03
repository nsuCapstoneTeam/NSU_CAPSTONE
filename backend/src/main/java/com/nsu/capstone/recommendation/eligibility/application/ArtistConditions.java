package com.nsu.capstone.recommendation.eligibility.application;

import com.nsu.capstone.event.recommendation.EligibilityInput;
import com.nsu.capstone.recommendation.eligibility.domain.ArtistProfile;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleSlot;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleStatus;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 아티스트 단계의 필수 조건(SSOT AI-MATCH-051, 판정식은 ADR recommendation_eligibility/00). 추천 후보 거르기와
 * PRIVATE 행사 열람 판정이 같은 식을 쓰도록 한곳에 둔다(ADR event_management/06 결정 5).
 */
final class ArtistConditions {

    private static final int PROVINCE_CODE_LENGTH = 2;

    /**
     * 탈락 사유. 이름이 eligibility.rejected 지표의 condition 태그 값이 된다. 식별자는 태그에 넣지 않는다.
     */
    enum Rejection {
        COPYRIGHT,
        ACCOUNT,
        PROFILE_MISSING,
        PROFILE_INCOMPLETE,
        SCHEDULE_INVALID,
        SCHEDULE_BLOCKED,
        SCHEDULE_NOT_COVERED,
        REGION,
        BUDGET,
        PERFORMANCE_TYPE
    }

    private ArtistConditions() {}

    /**
     * 아티스트 단계에서 처음 실패한 조건. 모두 통과하면 null이다. 순서는 판정 순서와 같다.
     */
    static Rejection firstFailure(EligibilityInput event, ArtistProfile profile, List<ScheduleSlot> slots) {
        if (profile == null) {
            return Rejection.PROFILE_MISSING;
        }
        if (isProfileIncomplete(event, profile)) {
            return Rejection.PROFILE_INCOMPLETE;
        }
        if (hasIncompleteSchedule(slots)) {
            return Rejection.SCHEDULE_INVALID;
        }
        if (hasBlockedOverlap(event, slots)) {
            return Rejection.SCHEDULE_BLOCKED;
        }
        if (!isCoveredByAvailable(event, slots)) {
            return Rejection.SCHEDULE_NOT_COVERED;
        }
        if (!isRegionReachable(event, profile)) {
            return Rejection.REGION;
        }
        if (!isBudgetWithinRange(event, profile)) {
            return Rejection.BUDGET;
        }
        if (!isPerformanceTypeMatched(event, profile)) {
            return Rejection.PERFORMANCE_TYPE;
        }
        return null;
    }

    /**
     * 막힌 일정(HOLD·BOOKED·UNAVAILABLE)이 행사 시간대와 겹치는지 본다. 구간은 [시작, 끝)라서 끝이
     * 맞닿기만 한 막힌 일정은 겹치지 않는다. 겹치면 AVAILABLE이 덮고 있어도 실패한다.
     */
    private static boolean hasBlockedOverlap(EligibilityInput event, List<ScheduleSlot> slots) {
        return slots.stream()
                .anyMatch(slot -> slot.status() != ScheduleStatus.AVAILABLE
                        && slot.start().isBefore(event.end())
                        && slot.end().isAfter(event.start()));
    }

    /**
     * 이어지거나 겹치는 AVAILABLE 일정을 합쳐 행사 시간대 전체를 덮는지 본다. 끝과 시작이 같은 두 일정은
     * 빈틈 없이 이어진다.
     */
    private static boolean isCoveredByAvailable(EligibilityInput event, List<ScheduleSlot> slots) {
        LocalDateTime coveredUntil = event.start();
        List<ScheduleSlot> available = slots.stream()
                .filter(slot -> slot.status() == ScheduleStatus.AVAILABLE)
                .sorted(Comparator.comparing(ScheduleSlot::start))
                .toList();
        for (ScheduleSlot slot : available) {
            if (slot.start().isAfter(coveredUntil)) {
                break;
            }
            if (slot.end().isAfter(coveredUntil)) {
                coveredUntil = slot.end();
            }
        }
        return !coveredUntil.isBefore(event.end());
    }

    /**
     * 창구가 값을 null로 주었거나 값이 빠지거나 시작·끝이 뒤집힌 슬롯이 있으면 창구가 계약을 어긴 것으로 본다. 키가 없거나 빈
     * 목록이면 행사 시간대에 일정이 없다는 뜻이라 SCHEDULE_NOT_COVERED로 센다. 어느 쪽이든 판정은 실패다.
     */
    private static boolean hasIncompleteSchedule(List<ScheduleSlot> slots) {
        return slots == null || slots.stream().anyMatch(ArtistConditions::isIncomplete);
    }

    private static boolean isIncomplete(ScheduleSlot slot) {
        // 시작이 끝보다 늦거나 같은 슬롯도 상태와 관계없이 잘못된 값이다. 그 아티스트의 일정 조건은 실패(fail-closed)다.
        return slot == null
                || slot.start() == null
                || slot.end() == null
                || slot.status() == null
                || !slot.start().isBefore(slot.end());
    }

    /**
     * 판정에 쓰는 프로필 값이 비었거나(출연료·공연 가능지역 미입력, 행사가 형태를 지정했는데 공연 형태 미입력. 목록은 null과 빈 목록 모두)
     * 출연료가 음수면 프로필이 덜 채워진 것으로 본다. 진짜 탈락 사유(예산·지역·형태 불일치)와 지표를 나누려는
     * 것이고, 어느 쪽이든 판정은 실패다.
     */
    private static boolean isProfileIncomplete(EligibilityInput event, ArtistProfile profile) {
        return isBlank(profile.performableRegionCodes())
                || profile.feeMin() == null
                || profile.feeMin() < 0
                || (event.artistType() != null && isBlank(profile.performanceTypes()));
    }

    private static boolean isBlank(Set<?> values) {
        return values == null || values.isEmpty();
    }

    private static boolean isRegionReachable(EligibilityInput event, ArtistProfile profile) {
        Set<String> regionCodes = profile.performableRegionCodes();
        return regionCodes.contains(event.regionCode())
                || regionCodes.contains(event.regionCode().substring(0, PROVINCE_CODE_LENGTH));
    }

    private static boolean isBudgetWithinRange(EligibilityInput event, ArtistProfile profile) {
        return profile.feeMin() <= event.budgetMax();
    }

    private static boolean isPerformanceTypeMatched(EligibilityInput event, ArtistProfile profile) {
        if (event.artistType() == null) {
            return true;
        }
        return profile.performanceTypes().contains(event.artistType());
    }
}
