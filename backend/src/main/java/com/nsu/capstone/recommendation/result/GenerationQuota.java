package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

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
        Duration wait = untilTheEventAllowsAnother(eventId, now);
        if (wait.isPositive()) {
            // 남은 시간을 올림한 초다. 그만큼 기다리면 다시 시도할 수 있다.
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, wait.plusNanos(999_999_999).toSeconds());
        }
    }

    private Duration untilTheEventAllowsAnother(UUID eventId, Instant now) {
        return results.latestCreatedAt(eventId)
                .map(latest -> Duration.between(now, latest.plus(limits.eventInterval())))
                .orElse(Duration.ZERO);
    }
}
