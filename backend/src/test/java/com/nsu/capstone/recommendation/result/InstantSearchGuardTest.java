package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InstantSearchGuardTest {

    private final UUID caller = UUID.randomUUID();

    @Test
    void refusesASecondSearchOfTheSameAccountWithRetryAfterOneSecond() {
        InstantSearchGuard guard = guard(4);
        guard.enter(caller);

        assertRefused(() -> guard.enter(caller), ErrorCode.TOO_MANY_REQUESTS, 1L);
    }

    private static InstantSearchGuard guard(int maxConcurrent) {
        return new InstantSearchGuard(new InstantSearchProperties(maxConcurrent));
    }

    private static void assertRefused(Runnable entering, ErrorCode code, Long retryAfterSeconds) {
        assertThatThrownBy(entering::run).isInstanceOfSatisfying(BusinessException.class, refused -> {
            assertThat(refused.getErrorCode()).isEqualTo(code);
            assertThat(refused.getRetryAfterSeconds()).isEqualTo(retryAfterSeconds);
        });
    }
}
