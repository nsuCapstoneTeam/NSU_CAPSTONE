package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class InstantSearchGuardTest {

    private final UUID caller = UUID.randomUUID();

    @Test
    void refusesASecondSearchOfTheSameAccountWithRetryAfterOneSecond() {
        InstantSearchGuard guard = guard(4);
        guard.enter(caller);

        assertRefused(() -> guard.enter(caller), ErrorCode.TOO_MANY_REQUESTS, 1L);
    }

    @Test
    void refusesAnotherAccountWhenEveryPlaceIsTakenWithoutMarkingItAsSearching() {
        InstantSearchGuard guard = guard(1);
        guard.enter(caller);
        UUID other = UUID.randomUUID();

        assertRefused(() -> guard.enter(other), ErrorCode.RECOMMENDATION_UNAVAILABLE, null);
        // 진행 중 표시가 남았다면 두 번째 거절은 429가 된다.
        assertRefused(() -> guard.enter(other), ErrorCode.RECOMMENDATION_UNAVAILABLE, null);
    }

    /** 상한 포화는 503의 완료 줄만으로는 AI 장애와 구별되지 않는다. 계정 식별자는 남기지 않는다. */
    @Test
    void warnsWithoutTheAccountIdWhenEveryPlaceIsTaken() {
        InstantSearchGuard guard = guard(1);
        guard.enter(caller);
        Logger logger = (Logger) LoggerFactory.getLogger(InstantSearchGuard.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertRefused(() -> guard.enter(UUID.randomUUID()), ErrorCode.RECOMMENDATION_UNAVAILABLE, null);
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN, "즉시 추천의 서버 전체 동시 상한이 차서 검색을 거절했다: 상한 1"));
    }

    @Test
    void releasesTheAccountAndThePlaceWhenASearchEndsWithAnException() {
        InstantSearchGuard guard = guard(1);

        assertThatThrownBy(() -> {
                    try (InstantSearchGuard.Pass pass = guard.enter(caller)) {
                        throw new IllegalStateException("검색 실패");
                    }
                })
                .isInstanceOf(IllegalStateException.class);

        try (InstantSearchGuard.Pass pass = guard.enter(caller)) {
            assertThat(pass).isNotNull();
        }
        try (InstantSearchGuard.Pass pass = guard.enter(UUID.randomUUID())) {
            assertThat(pass).isNotNull();
        }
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
