package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * id로 행사 하나를 읽는 유일한 길(ADR event_management/04).
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class EventAccess {

    /**
     * 호출하는 쪽의 의도. 행 잠금, 누가 할 수 있는지, 행사 상태가 허용하는지는 의도에서 정해지고 호출하는 쪽이
     * 고르지 않는다. 03 행사 API §5.2의 표와 §9의 검사 순서를 그대로 옮겼다.
     */
    public enum Operation {

        /** 상세 조회. 볼 수 있으면 된다. */
        VIEW(Lock.NONE, Who.VIEWER, State.ANY),
        /** 수정. 취소 409 → 시작 409. 행을 잠가 동시에 온 취소·수정이 서로를 덮어쓰지 못하게 한다(03 §5.4). */
        UPDATE(Lock.WRITE, Who.OWNER, State.OPEN_AND_NOT_STARTED),
        /** 취소. 이미 취소됐으면 시작 여부와 관계없이 통과하고(200, 03 §5.5), 아니면 시작 409다. */
        CANCEL(Lock.WRITE, Who.OWNER, State.CANCEL_IS_REPEATABLE),
        /** 삭제. 상태와 시작 여부를 보지 않는다(03 §5.6). */
        DELETE(Lock.WRITE, Who.OWNER, State.ANY),
        /** 추천 입력(03 §8.1). 행사를 한 번 읽어 고정할 뿐이라 잠그지 않는다(03 §8.4). */
        RECOMMEND(Lock.NONE, Who.OWNER, State.OPEN_AND_NOT_STARTED),
        /** 댓글 읽기·쓰기(10 댓글 API). PUBLIC 행사만 통과하고 상태는 보지 않는다. 잠그지 않는다. */
        COMMENT(Lock.NONE, Who.PUBLIC_ONLY, State.ANY),
        /** 추천 결과 곡 재생(ADR recommendation_generation/03). 등록자만 하고, 취소·시작한 행사의 결과도 본다. 잠그지 않는다. */
        RECOMMENDATION_RESULT(Lock.NONE, Who.OWNER, State.ANY),
        /** 지원(ADR offers/00 결정 6). 볼 수 있는 사람이 하고 취소·시작한 행사에는 못 한다. 잠그지 않는다. */
        APPLY(Lock.NONE, Who.VIEWER, State.OPEN_AND_NOT_STARTED),
        /** 섭외 요청 보내기(ADR offers/00 결정 6). */
        OFFER(Lock.WRITE, Who.OWNER, State.OPEN_AND_NOT_STARTED),
        /** 섭외 건 목록 읽기(결정 6). 등록자만 하고 행사 상태는 보지 않는다. */
        OFFER_LIST(Lock.NONE, Who.OWNER, State.ANY);

        private enum Lock {
            NONE,
            WRITE
        }

        private enum Who {
            VIEWER,
            OWNER,
            PUBLIC_ONLY
        }

        private enum State {
            ANY,
            OPEN_AND_NOT_STARTED,
            CANCEL_IS_REPEATABLE
        }

        private final Lock lock;
        private final Who who;
        private final State state;

        Operation(Lock lock, Who who, State state) {
            this.lock = lock;
            this.who = who;
            this.state = state;
        }

        boolean locksRow() {
            return lock == Lock.WRITE;
        }

        /**
         * 이미 읽은 행사에 검사를 순서대로 적용한다. ① 볼 수 없으면 404, ② 볼 수 있지만 등록자가
         * 아니면 403(등록자만 하는 일일 때), ③ 상태. 순서가 바뀌면 PRIVATE 행사의 존재가 드러나거나 취소된
         * 행사의 재취소가 409가 된다. 시작 판정은 {@link Event#hasStarted(Clock)}다.
         * PRIVATE 열람 판정은 볼 수 있는 사람이 하는 연산(`Who.VIEWER`: 상세 조회 VIEW, 지원 APPLY)에서만 부른다. 다른 연산에서 등록자가 아닌 사람의
         * PRIVATE 행사는 판정 없이 404다. 쓰기 트랜잭션은 행사와 판정 값을 한 시점으로 읽지 않기 때문이다. 지원은
         * 호출하는 쪽이 REPEATABLE READ로 한 시점에서 읽는다(ADR offers/00 D7, event_management/06 결정 15).
         */
        void admit(Event event, UUID userId, CanViewPrivateEvent seat, Clock clock) {
            boolean owner = event.getEventPartnerId().equals(userId);
            boolean visible = event.getVisibility() == Visibility.PUBLIC
                    || (who != Who.PUBLIC_ONLY
                            && (owner || (who == Who.VIEWER && grantsPrivateView(seat, event, userId))));
            if (!visible) {
                throw new BusinessException(ErrorCode.EVENT_NOT_FOUND);
            }
            if (who == Who.OWNER && !owner) {
                throw new BusinessException(ErrorCode.ACCESS_DENIED);
            }
            if (state == State.ANY) {
                return;
            }
            if (event.isCancelled()) {
                if (state == State.OPEN_AND_NOT_STARTED) {
                    throw new BusinessException(ErrorCode.EVENT_CANCELLED);
                }
                return;
            }
            if (event.hasStarted(clock)) {
                throw new BusinessException(ErrorCode.EVENT_ALREADY_STARTED);
            }
        }
    }

    /**
     * 판정이 예외로 끝나면 볼 수 없는 것으로 본다. 500으로 두면 등록자가 아닌 사람이 있는 PRIVATE 행사와 없는
     * 행사를 상태 코드로 가를 수 있다(ADR event_management/06 결정 2).
     */
    private static boolean grantsPrivateView(CanViewPrivateEvent seat, Event event, UUID userId) {
        try {
            return seat.canView(event, userId);
        } catch (RuntimeException cause) {
            log.error("PRIVATE 행사 열람 판정에 실패해 거부했다: eventId={}, viewerId={}", event.getId(), userId, cause);
            return false;
        }
    }

    private final EventRepository events;
    private final CanViewPrivateEvent seat;
    private final Clock clock;

    /**
     * 행사를 읽어 {@code operation}이 허용되는지 판정하고 돌려준다. 없거나 삭제됐으면 404다. UPDATE·CANCEL·
     * DELETE는 등록자면 행을 잠그고 읽는다(잠금은 트랜잭션이 필요하다). 등록자가 아닌 사람은 잠금 조회에서 행을
     * 찾지 못해 잠그지 않고 읽은 뒤 404·403으로 끝난다. 잠그는 연산은 모두 등록자만 하는 일이어야 한다
     * (ADR event_management/06 결정 7). 트랜잭션은 열지 않고 부르는 쪽의 것을 쓴다.
     */
    public Event load(UUID eventId, UUID userId, Operation operation) {
        Optional<Event> owned = operation.locksRow()
                ? events.findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(eventId, userId)
                : Optional.empty();
        Event event = owned.or(() -> events.findByIdAndDeletedAtIsNull(eventId))
                .orElseThrow(() -> new BusinessException(ErrorCode.EVENT_NOT_FOUND));
        // 두 조회 사이에 커밋된 자기 행사다. 잠그지 않은 행으로는 쓰지 않는다
        if (operation.locksRow() && owned.isEmpty() && event.getEventPartnerId().equals(userId)) {
            throw new BusinessException(ErrorCode.EVENT_NOT_FOUND);
        }
        operation.admit(event, userId, seat, clock);
        return event;
    }
}
