package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.region.RegionRepository;
import com.nsu.capstone.event.repository.EventSearchRepository;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 행사 찾기(15 행사 찾기 API, ADR event_management/07). 읽기만 한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class EventSearchService {

    private final EventSearchRepository events;
    private final RegionRepository regions;
    private final CanViewPrivateEvents canViewPrivateEvents;
    private final Clock clock;

    /** 한 요청의 행사와 열람 판정을 같은 시점으로 읽는다(ADR event_management/07 결정 7). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EventSlice search(UUID viewerId, EventSearchCondition condition, @Nullable EventCursor cursor, int size) {
        requireKnownRegion(condition);
        Instant now = clock.instant();
        Set<UUID> visiblePrivate = visiblePrivate(viewerId, condition, now, cursor);
        List<Event> found = events.findPage(condition, viewerId, visiblePrivate, now, cursor, size + 1);
        boolean more = found.size() > size;
        List<Event> page = more ? found.subList(0, size) : found;
        logExposedPrivate(viewerId, page, visiblePrivate);
        return new EventSlice(page, more ? EventCursor.of(page.getLast()).encode() : null);
    }

    /** {@link #search}를 끝까지 넘겨 받는 행사를 시·군·구별로 센다. 행사 내용이 나가지 않아 허용 로그가 없다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RegionCounts countByRegion(UUID viewerId, EventSearchCondition condition) {
        requireKnownRegion(condition);
        Instant now = clock.instant();
        Set<UUID> visiblePrivate = visiblePrivate(viewerId, condition, now, null);
        return RegionCounts.of(events.countByRegion(condition, viewerId, visiblePrivate, now));
    }

    /** 판정으로 열어 준 남의 PRIVATE 행사가 실린 페이지만 한 줄 남긴다(ADR event_management/07 결정 8). */
    private static void logExposedPrivate(UUID viewerId, List<Event> page, Set<UUID> visiblePrivate) {
        List<UUID> exposed =
                page.stream().map(Event::getId).filter(visiblePrivate::contains).toList();
        if (!exposed.isEmpty()) {
            log.info("PRIVATE 행사 목록 노출을 허용했다: viewerId={}, eventIds={}", viewerId, exposed);
        }
    }

    private Set<UUID> visiblePrivate(
            UUID viewerId, EventSearchCondition condition, Instant now, @Nullable EventCursor cursor) {
        if (condition.visibility() == Visibility.PUBLIC) {
            return Set.of();
        }
        return canViewPrivateEvents.visibleAmong(
                viewerId, () -> events.findPrivateCandidates(condition, viewerId, now, cursor));
    }

    /** 지역 목록(03 §7)에 없는 코드는 400이다. 공개된 지역 목록만 읽는다. */
    private void requireKnownRegion(EventSearchCondition condition) {
        boolean unknownProvince =
                condition.provinceCode() != null && !regions.existsByProvinceCode(condition.provinceCode());
        boolean unknownDistrict = condition.districtCode() != null && !regions.existsById(condition.districtCode());
        if (unknownProvince || unknownDistrict) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
