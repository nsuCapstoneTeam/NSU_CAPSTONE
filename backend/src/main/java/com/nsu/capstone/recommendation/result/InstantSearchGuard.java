package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 같은 계정 동시 1건과 서버 전체 동시 N건(02 §8.4·§8.5).
 *
 * <p>shortcut: 상태가 프로세스 메모리에 있어 서버 1대를 전제한다, 서버를 늘릴 때 NSU-88 잠금의 범위 키로 옮기고 전체 상한을 나눈다
 * (ADR recommendation_generation/01 §7.4).
 */
@Slf4j
@Component
class InstantSearchGuard {

    /** 앞 요청이 끝나는 시각은 모른다. 곧 다시 보내도 된다는 최솟값이다. */
    private static final long RETRY_AFTER_SECONDS = 1;

    private final Set<UUID> searching = ConcurrentHashMap.newKeySet();

    private final int maxConcurrent;

    private final Semaphore places;

    InstantSearchGuard(InstantSearchProperties properties) {
        maxConcurrent = properties.maxConcurrent();
        places = new Semaphore(maxConcurrent);
    }

    Pass enter(UUID callerId) {
        if (!searching.add(callerId)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, RETRY_AFTER_SECONDS);
        }
        if (!places.tryAcquire()) {
            searching.remove(callerId);
            log.warn("즉시 추천의 서버 전체 동시 상한이 차서 검색을 거절했다: 상한 {}", maxConcurrent);
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
        return new Pass(callerId);
    }

    /** 닫으면 계정 표시와 자리를 함께 푼다. try-with-resources로 한 번만 닫는다. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    final class Pass implements AutoCloseable {

        private final UUID callerId;

        @Override
        public void close() {
            places.release();
            searching.remove(callerId);
        }
    }
}
