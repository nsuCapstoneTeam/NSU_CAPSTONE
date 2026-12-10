package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.VenueType;
import com.nsu.capstone.event.domain.Visibility;
import java.time.LocalDate;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * 행사 찾기의 검색 조건(15 §3). 모두 선택이고 함께 오면 모두 맞아야 한다. 값의 형식은 만드는 쪽이 검사한다.
 *
 * @param provinceCode 시·도 2자리. `districtCode`와 함께 오지 않는다
 * @param districtCode 시·군·구 5자리
 * @param genres 비면 거르지 않는다. 하나라도 겹치면 맞는다
 * @param venueTypes 보내면 장소 종류가 null인 행사는 맞지 않는다(ADR event_management/08 결정 9)
 */
public record EventSearchCondition(
        @Nullable String provinceCode,
        @Nullable String districtCode,
        @Nullable LocalDate startDateFrom,
        @Nullable LocalDate startDateTo,
        Set<Genre> genres,
        Set<EventType> eventTypes,
        Set<VenueType> venueTypes,
        @Nullable Long feeMin,
        @Nullable Visibility visibility) {}
