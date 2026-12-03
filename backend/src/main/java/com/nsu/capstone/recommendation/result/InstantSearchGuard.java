package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

class InstantSearchGuard {

    /** 앞 요청이 끝나는 시각은 모른다. 곧 다시 보내도 된다는 최솟값이다. */
    private static final long RETRY_AFTER_SECONDS = 1;

    private final Set<UUID> searching = ConcurrentHashMap.newKeySet();

    InstantSearchGuard(InstantSearchProperties properties) {}

    Pass enter(UUID callerId) {
        if (!searching.add(callerId)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, RETRY_AFTER_SECONDS);
        }
        return new Pass();
    }

    final class Pass implements AutoCloseable {

        @Override
        public void close() {}
    }
}
