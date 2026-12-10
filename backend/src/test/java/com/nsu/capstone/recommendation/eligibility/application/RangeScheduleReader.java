package com.nsu.capstone.recommendation.eligibility.application;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleSlot;
import java.util.List;
import java.util.UUID;

/** 시간 범위 조회만 쓰는 판정(추천 Eligibility, 상세 열람) 테스트의 일정 원천. lambda로 쓴다. */
@FunctionalInterface
interface RangeScheduleReader extends ArtistScheduleReader {

    static ArtistScheduleReader of(RangeScheduleReader reader) {
        return reader;
    }

    @Override
    default List<ScheduleSlot> findTouchingAny(UUID artistId, List<Event> events) {
        throw new UnsupportedOperationException("시간 범위 조회만 쓰는 판정이다");
    }
}
