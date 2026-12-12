package com.nsu.capstone.event.application;

import static com.nsu.capstone.event.EventContentFixtures.with;
import static com.nsu.capstone.event.application.EventAccess.Operation.APPLY;
import static com.nsu.capstone.event.application.EventAccess.Operation.CANCEL;
import static com.nsu.capstone.event.application.EventAccess.Operation.COMMENT;
import static com.nsu.capstone.event.application.EventAccess.Operation.DELETE;
import static com.nsu.capstone.event.application.EventAccess.Operation.OFFER;
import static com.nsu.capstone.event.application.EventAccess.Operation.OFFER_LIST;
import static com.nsu.capstone.event.application.EventAccess.Operation.RECOMMEND;
import static com.nsu.capstone.event.application.EventAccess.Operation.RECOMMENDATION_RESULT;
import static com.nsu.capstone.event.application.EventAccess.Operation.UPDATE;
import static com.nsu.capstone.event.application.EventAccess.Operation.VIEW;
import static com.nsu.capstone.event.domain.Visibility.PRIVATE;
import static com.nsu.capstone.event.domain.Visibility.PUBLIC;
import static com.nsu.capstone.global.exception.ErrorCode.ACCESS_DENIED;
import static com.nsu.capstone.global.exception.ErrorCode.EVENT_ALREADY_STARTED;
import static com.nsu.capstone.global.exception.ErrorCode.EVENT_CANCELLED;
import static com.nsu.capstone.global.exception.ErrorCode.EVENT_NOT_FOUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.event.application.EventAccess.Operation;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

/**
 * 404 → 403 → 409(취소) → 409(시작) 검사 순서(03 §5.2, §9, §8.1)를 고정하는 순수 단위 테스트. Spring도 DB도
 * 쓰지 않는다. 표의 한 줄이 계약의 한 줄이다. 행사는 2026-11-06 18:00(KST)에 시작한다. "시작함"은 시계를 그
 * 순간으로 놓은 것이다.
 */
@DisplayName("EventAccess: 검사 순서")
class EventAccessTest {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final Clock BEFORE_START = Clock.fixed(Instant.parse("2026-10-18T01:00:00Z"), SEOUL);
    static final Clock AT_START = Clock.fixed(Instant.parse("2026-11-06T09:00:00Z"), SEOUL);
    static final UUID OWNER = UUID.randomUUID();
    static final UUID OTHER = UUID.randomUUID();

    static Event event(Visibility visibility, boolean cancelled) {
        Event event = Event.register(UUID.randomUUID(), OWNER, with(b -> b.visibility = visibility), BEFORE_START);
        if (cancelled) {
            event.cancel(BEFORE_START);
        }
        return event;
    }

    /** null이면 통과다. */
    static ErrorCode outcome(
            Operation operation, UUID viewer, Visibility visibility, boolean seat, boolean cancelled, boolean started) {
        try {
            operation.admit(event(visibility, cancelled), viewer, (e, v) -> seat, started ? AT_START : BEFORE_START);
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    // 연산, 호출자, 공개 범위, PRIVATE 열람 판정(NSU-127 자리)이 허용하는가, 취소됐는가, 시작했는가 -> 기대 결과(null = 통과)
    static Stream<Arguments> table() {
        return Stream.of(
                // 수정: 열람(404) -> 등록자(403) -> 취소(409) -> 시작(409)
                Arguments.of(UPDATE, OWNER, PUBLIC, false, false, false, null),
                Arguments.of(UPDATE, OWNER, PUBLIC, false, true, false, EVENT_CANCELLED),
                Arguments.of(UPDATE, OWNER, PUBLIC, false, false, true, EVENT_ALREADY_STARTED),
                Arguments.of(UPDATE, OWNER, PUBLIC, false, true, true, EVENT_CANCELLED),
                Arguments.of(UPDATE, OWNER, PRIVATE, false, false, false, null),
                Arguments.of(UPDATE, OTHER, PUBLIC, false, true, true, ACCESS_DENIED),
                Arguments.of(UPDATE, OTHER, PRIVATE, false, true, true, EVENT_NOT_FOUND),
                Arguments.of(UPDATE, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND),
                // 취소: 이미 취소됐으면 시작 여부와 관계없이 통과(200), 아니면 시작 409
                Arguments.of(CANCEL, OWNER, PUBLIC, false, false, false, null),
                Arguments.of(CANCEL, OWNER, PUBLIC, false, false, true, EVENT_ALREADY_STARTED),
                Arguments.of(CANCEL, OWNER, PUBLIC, false, true, false, null),
                Arguments.of(CANCEL, OWNER, PUBLIC, false, true, true, null),
                Arguments.of(CANCEL, OTHER, PUBLIC, false, false, false, ACCESS_DENIED),
                Arguments.of(CANCEL, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(CANCEL, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND),
                // 삭제: 상태와 시작 여부를 보지 않는다
                Arguments.of(DELETE, OWNER, PUBLIC, false, true, true, null),
                Arguments.of(DELETE, OWNER, PUBLIC, false, false, true, null),
                Arguments.of(DELETE, OTHER, PUBLIC, false, false, false, ACCESS_DENIED),
                Arguments.of(DELETE, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(DELETE, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND),
                // 추천 입력: 수정과 같은 순서(03 §8.1). 등록자만 한다.
                Arguments.of(RECOMMEND, OWNER, PUBLIC, false, false, false, null),
                Arguments.of(RECOMMEND, OWNER, PUBLIC, false, true, true, EVENT_CANCELLED),
                Arguments.of(RECOMMEND, OWNER, PUBLIC, false, false, true, EVENT_ALREADY_STARTED),
                Arguments.of(RECOMMEND, OTHER, PUBLIC, false, false, false, ACCESS_DENIED),
                Arguments.of(RECOMMEND, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(RECOMMEND, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND),
                // 추천 결과 재생(ADR recommendation_generation/03 E1): 등록자만 한다. 취소·시작한 행사도 통과한다.
                Arguments.of(RECOMMENDATION_RESULT, OWNER, PUBLIC, false, true, true, null),
                Arguments.of(RECOMMENDATION_RESULT, OWNER, PRIVATE, false, true, true, null),
                Arguments.of(RECOMMENDATION_RESULT, OTHER, PUBLIC, false, false, false, ACCESS_DENIED),
                Arguments.of(RECOMMENDATION_RESULT, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(RECOMMENDATION_RESULT, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND),
                // 상세: 볼 수 있으면 된다. 상태는 보지 않는다.
                Arguments.of(VIEW, OTHER, PUBLIC, false, true, true, null),
                Arguments.of(VIEW, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(VIEW, OTHER, PRIVATE, true, false, false, null),
                Arguments.of(VIEW, OWNER, PRIVATE, false, true, true, null),
                // 댓글: PUBLIC만 통과한다(10 §7.1). 상태는 보지 않고, PRIVATE은 등록자도 404다.
                Arguments.of(COMMENT, OWNER, PUBLIC, false, true, true, null),
                Arguments.of(COMMENT, OTHER, PUBLIC, false, true, true, null),
                Arguments.of(COMMENT, OWNER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(COMMENT, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND),
                // 지원(ADR offers/00 결정 6): 볼 수 있으면 하고, 취소 409 → 시작 409. PRIVATE 판정은 VIEW와 APPLY에서 돈다
                Arguments.of(APPLY, OTHER, PUBLIC, false, false, false, null),
                Arguments.of(APPLY, OTHER, PUBLIC, false, true, false, EVENT_CANCELLED),
                Arguments.of(APPLY, OTHER, PUBLIC, false, false, true, EVENT_ALREADY_STARTED),
                Arguments.of(APPLY, OTHER, PUBLIC, false, true, true, EVENT_CANCELLED),
                Arguments.of(APPLY, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(APPLY, OTHER, PRIVATE, true, false, false, null),
                Arguments.of(APPLY, OTHER, PRIVATE, true, true, false, EVENT_CANCELLED),
                Arguments.of(APPLY, OWNER, PRIVATE, false, false, false, null),
                // 섭외 요청 보내기(결정 6): 등록자만 하고, 취소 409 → 시작 409. 행을 잠근다
                Arguments.of(OFFER, OWNER, PUBLIC, false, false, false, null),
                Arguments.of(OFFER, OWNER, PRIVATE, false, false, false, null),
                Arguments.of(OFFER, OWNER, PUBLIC, false, true, false, EVENT_CANCELLED),
                Arguments.of(OFFER, OWNER, PUBLIC, false, false, true, EVENT_ALREADY_STARTED),
                Arguments.of(OFFER, OTHER, PUBLIC, false, false, false, ACCESS_DENIED),
                Arguments.of(OFFER, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(OFFER, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND),
                // 섭외 건 목록(결정 6): 등록자만 보고 행사 상태는 보지 않는다. 잠그지 않는다
                Arguments.of(OFFER_LIST, OWNER, PUBLIC, false, true, true, null),
                Arguments.of(OFFER_LIST, OWNER, PRIVATE, false, false, true, null),
                Arguments.of(OFFER_LIST, OTHER, PUBLIC, false, false, false, ACCESS_DENIED),
                Arguments.of(OFFER_LIST, OTHER, PRIVATE, false, false, false, EVENT_NOT_FOUND),
                Arguments.of(OFFER_LIST, OTHER, PRIVATE, true, false, false, EVENT_NOT_FOUND));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("table")
    @DisplayName("연산마다 계약의 검사 순서를 따른다")
    void followsTheContractOrder(
            Operation operation,
            UUID viewer,
            Visibility visibility,
            boolean seat,
            boolean cancelled,
            boolean started,
            ErrorCode expected) {
        assertThat(outcome(operation, viewer, visibility, seat, cancelled, started))
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("표가 모든 연산을 다룬다. 연산을 더하면 이 표에도 줄을 더해야 한다")
    void tableCoversEveryOperation() {
        Set<Operation> covered = new HashSet<>();
        table().forEach(arguments -> covered.add((Operation) arguments.get()[0]));

        assertThat(covered).isEqualTo(EnumSet.allOf(Operation.class));
    }

    @Test
    @DisplayName("행을 잠그는 연산은 모두 등록자만 하는 연산이다. load는 등록자가 아닌 사람의 행을 잠그지 않는다")
    void everyLockingOperationIsOwnerOnly() {
        for (Operation operation : Operation.values()) {
            if (!operation.locksRow()) {
                continue;
            }
            assertThat(outcome(operation, OTHER, PUBLIC, false, false, false))
                    .as("%s", operation)
                    .isEqualTo(ACCESS_DENIED);
        }
    }

    @Test
    @DisplayName("PRIVATE 열람 판정은 등록자가 아닌 사람의 PRIVATE 상세 조회에서만 부른다")
    void privateSeatIsConsultedOnlyWhenANonOwnerViewsAPrivateEvent() {
        for (Operation operation : Operation.values()) {
            for (UUID viewer : new UUID[] {OWNER, OTHER}) {
                for (Visibility visibility : Visibility.values()) {
                    CanViewPrivateEvent seat = mock(CanViewPrivateEvent.class);

                    try {
                        operation.admit(event(visibility, false), viewer, seat, BEFORE_START);
                    } catch (BusinessException expected) {
                        // 거절은 표가 본다
                    }

                    if ((operation == VIEW || operation == APPLY) && viewer.equals(OTHER) && visibility == PRIVATE) {
                        verify(seat).canView(any(), eq(OTHER));
                    } else {
                        verifyNoInteractions(seat);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("PRIVATE 열람 판정이 예외로 끝나면 없는 행사와 같은 404이고 원인과 함께 ERROR 로그를 남긴다")
    void failingSeatIsDeniedAsNotFoundAndLogged() {
        EventRepository repository = mock(EventRepository.class);
        Event event = event(PRIVATE, false);
        when(repository.findByIdAndDeletedAtIsNull(event.getId())).thenReturn(Optional.of(event));
        IllegalStateException cause = new IllegalStateException("일정 창구 고장");
        EventAccess access = new EventAccess(
                repository,
                (e, v) -> {
                    throw cause;
                },
                BEFORE_START);
        Logger logger = (Logger) LoggerFactory.getLogger(EventAccess.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);

        try {
            assertThatThrownBy(() -> access.load(event.getId(), OTHER, VIEW))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(EVENT_NOT_FOUND));
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.ERROR);
            assertThat(line.getFormattedMessage())
                    .isEqualTo("PRIVATE 행사 열람 판정에 실패해 거부했다: eventId=%s, viewerId=%s".formatted(event.getId(), OTHER));
            assertThat(line.getThrowableProxy().getMessage()).isEqualTo("일정 창구 고장");
        });
    }

    @Test
    @DisplayName("load는 수정·취소·삭제에만 잠금 조회를 쓴다")
    void loadChoosesTheLockingQueryOnlyForMutatingOperations() {
        EventRepository repository = mock(EventRepository.class);
        EventAccess access = new EventAccess(repository, (e, v) -> false, BEFORE_START);
        Event event = event(PUBLIC, false);
        when(repository.findByIdAndDeletedAtIsNull(event.getId())).thenReturn(Optional.of(event));
        when(repository.findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(event.getId(), OWNER))
                .thenReturn(Optional.of(event));

        for (Operation operation : Operation.values()) {
            assertThat(access.load(event.getId(), OWNER, operation)).isSameAs(event);
        }

        verify(repository, times(6))
                .findByIdAndDeletedAtIsNull(
                        event.getId()); // VIEW, RECOMMEND, COMMENT, RECOMMENDATION_RESULT, APPLY, OFFER_LIST
        verify(repository, times(4)) // UPDATE, CANCEL, DELETE, OFFER
                .findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(event.getId(), OWNER);
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("잠금 조회가 놓친 등록자의 수정·취소·삭제는 잠그지 않은 행으로 진행하지 않고 404다")
    void ownerWhoseLockingQueryMissedTheEventIsNotFound() {
        EventRepository repository = mock(EventRepository.class);
        Event event = event(PUBLIC, false);
        // 두 조회 사이에 행사가 커밋된 경우다
        when(repository.findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(event.getId(), OWNER))
                .thenReturn(Optional.empty());
        when(repository.findByIdAndDeletedAtIsNull(event.getId())).thenReturn(Optional.of(event));
        EventAccess access = new EventAccess(repository, (e, v) -> false, BEFORE_START);

        for (Operation operation : new Operation[] {UPDATE, CANCEL, DELETE, OFFER}) {
            assertThatThrownBy(() -> access.load(event.getId(), OWNER, operation))
                    .as("%s", operation)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(EVENT_NOT_FOUND));
        }
    }

    @Test
    @DisplayName("없거나 삭제한 행사는 어느 연산이든 404다")
    void missingEventIsNotFoundForEveryOperation() {
        EventRepository repository = mock(EventRepository.class);
        when(repository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.empty());
        when(repository.findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(Optional.empty());
        EventAccess access = new EventAccess(repository, (e, v) -> true, BEFORE_START);

        for (Operation operation : Operation.values()) {
            assertThatThrownBy(() -> access.load(UUID.randomUUID(), OWNER, operation))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(EVENT_NOT_FOUND));
        }
    }
}
