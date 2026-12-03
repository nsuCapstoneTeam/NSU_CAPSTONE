package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

class InstantSearchGuard {

    /** 앞 요청이 끝나는 시각은 모른다. 곧 다시 보내도 된다는 최솟값이다. */
    private static final long RETRY_AFTER_SECONDS = 1;

    private final Set<UUID> searching = ConcurrentHashMap.newKeySet();

    private final Semaphore places;

    InstantSearchGuard(InstantSearchProperties properties) {
        places = new Semaphore(properties.maxConcurrent());
    }

    Pass enter(UUID callerId) {
        if (!searching.add(callerId)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, RETRY_AFTER_SECONDS);
        }
        if (!places.tryAcquire()) {
            searching.remove(callerId);
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
        return new Pass();
    }

    final class Pass implements AutoCloseable {

        @Override
        public void close() {}
    }
}
