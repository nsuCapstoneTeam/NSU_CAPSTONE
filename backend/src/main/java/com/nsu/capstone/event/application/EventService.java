package com.nsu.capstone.event.application;

import com.nsu.capstone.event.application.EventAccess.Operation;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.EventContent;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.region.RegionRepository;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class EventService {

    private final EventRepository eventRepository;
    private final RegionRepository regionRepository;
    private final EventAccess access;
    private final Clock clock;
    private final HasOffers hasOffers;

    /**
     * 상세 조회. 등록자가 아니면 행사를 읽은 뒤 열람 자격(본인확인, 프로필, 일정)을 따로 조회한다. 그 사이의
     * 커밋이 섞여, 삭제된 행사를 새 자격으로 보는 일이 없게 모두 한 시점으로 읽는다(ADR event_management/06
     * 결정 3).
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Event get(UUID eventId, UUID viewerId) {
        Event event = access.load(eventId, viewerId, Operation.VIEW);
        if (event.getVisibility() == Visibility.PRIVATE
                && !event.getEventPartnerId().equals(viewerId)) {
            // 비공개 행사를 누가 열었는지 남긴다. 뜻은 열람 허가이고 응답 전송 성공은 아니다(ADR event_management/06 결정 8)
            log.info("PRIVATE 행사 열람을 허용했다: eventId={}, viewerId={}", event.getId(), viewerId);
        }
        return event;
    }

    /** 내 행사 목록. UPCOMING은 시작이 빠른 순, PAST는 늦은 순이고 시작이 같으면 id 순이다(03 §6). */
    @Transactional(readOnly = true)
    public Page<Event> listMine(UUID eventPartnerId, EventPeriod period, int page, int size) {
        Instant now = clock.instant();
        Sort.Direction direction = period == EventPeriod.UPCOMING ? Sort.Direction.ASC : Sort.Direction.DESC;
        Sort sort = Sort.by(direction, "startAt").and(Sort.by(Sort.Direction.ASC, "id"));
        PageRequest pageable = PageRequest.of(page, size, sort);

        // JPA의 offset은 int라서 넘으면 조회할 수 없다. 이만큼 뒤에는 항상 행이 없으므로
        // 전체 개수만 구해 마지막 페이지를 넘긴 요청과 같게 빈 페이지로 답한다.
        if ((long) page * size > Integer.MAX_VALUE) {
            long total = query(eventPartnerId, period, now, PageRequest.of(0, 1, sort))
                    .getTotalElements();
            return new PageImpl<>(List.of(), pageable, total);
        }
        return query(eventPartnerId, period, now, pageable);
    }

    private Page<Event> query(UUID eventPartnerId, EventPeriod period, Instant now, Pageable pageable) {
        return period == EventPeriod.UPCOMING
                ? eventRepository.findByEventPartnerIdAndDeletedAtIsNullAndStartAtGreaterThan(
                        eventPartnerId, now, pageable)
                : eventRepository.findByEventPartnerIdAndDeletedAtIsNullAndStartAtLessThanEqual(
                        eventPartnerId, now, pageable);
    }

    /**
     * `expectedRevision`이 있으면 저장된 버전과 비교해, 다른 화면이 먼저 저장한 행사를 덮어쓰지 않는다
     * (ADR event_management/07 결정 10). 행을 잠근 뒤에 비교하므로 동시에 온 수정 중 하나만 통과한다.
     */
    @Transactional
    public Event update(UUID eventId, UUID userId, EventContent content, @Nullable Long expectedRevision) {
        requireKnownRegion(content);
        Event event = access.load(eventId, userId, Operation.UPDATE);
        if (expectedRevision != null && !expectedRevision.equals(event.getRevision())) {
            throw new BusinessException(ErrorCode.EVENT_CHANGED);
        }
        // 공개 스위치가 꺼진 서버에서도 오래된 화면이 숨긴 행사를 되돌려 공개하지 못하게 한다(ADR event_management/07 결정 13)
        if (expectedRevision == null
                && event.getVisibility() == Visibility.PRIVATE
                && content.visibility() == Visibility.PUBLIC) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        content.requireStartAfter(clock);
        event.replace(content, clock);
        return event;
    }

    @Transactional
    public Event cancel(UUID eventId, UUID userId) {
        Event event = access.load(eventId, userId, Operation.CANCEL);
        event.cancel(clock);
        return event;
    }

    @Transactional
    public void delete(UUID eventId, UUID userId) {
        Event event = access.load(eventId, userId, Operation.DELETE);
        if (hasOffers.exists(eventId)) {
            throw new BusinessException(ErrorCode.EVENT_HAS_OFFERS);
        }
        event.delete(clock);
    }

    private void requireKnownRegion(EventContent content) {
        if (!regionRepository.existsById(content.regionCode())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
