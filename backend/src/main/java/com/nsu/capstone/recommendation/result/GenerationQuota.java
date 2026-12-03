package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 같은 행사의 재생성 간격과 사용자당 하루 생성 횟수(02 §5.2). 저장한 결과로 센다. */
@Component
@RequiredArgsConstructor
class GenerationQuota {

    private final ResultTable results;
    private final GenerationQuotaProperties limits;
    private final Clock clock;

    /** AI를 부르기 전의 검사. */
    void check(UUID requester, UUID eventId) {
        Instant now = clock.instant();
        Duration wait = longer(untilTheEventAllowsAnother(eventId, now), untilTheRequesterHasATurn(requester, now));
        if (wait.isPositive()) {
            // 남은 시간을 올림한 초다. 그만큼 기다리면 다시 시도할 수 있다.
            throw new BusinessException(
                    ErrorCode.TOO_MANY_REQUESTS, wait.plusNanos(999_999_999).toSeconds());
        }
    }

    /** 저장 트랜잭션 안의 재확인. 같은 요청자의 저장이 커밋할 때까지 기다린 뒤 다시 센다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void recheckInTransaction(UUID requester, UUID eventId) {
        results.lockRequester(requester);
        check(requester, eventId);
    }

    private Duration untilTheRequesterHasATurn(UUID requester, Instant now) {
        LocalDate today = LocalDate.ofInstant(now, Event.ZONE);
        Instant midnight = today.atStartOfDay(Event.ZONE).toInstant();
        if (results.countRequestedSince(requester, midnight) < limits.dailyLimit()) {
            return Duration.ZERO;
        }
        return Duration.between(now, today.plusDays(1).atStartOfDay(Event.ZONE));
    }

    private static Duration longer(Duration first, Duration second) {
        return first.compareTo(second) >= 0 ? first : second;
    }

    private Duration untilTheEventAllowsAnother(UUID eventId, Instant now) {
        return results.latestCreatedAt(eventId)
                .map(latest -> Duration.between(now, latest.plus(limits.eventInterval())))
                .orElse(Duration.ZERO);
    }
}
