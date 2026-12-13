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
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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

    /** 자리를 못 얻어 거절될 요청의 진행 중 표시가 잠깐이라도 보이면, 겹친 같은 계정 요청이 429가 된다. 경쟁 창을 고정할 수 없어 반복해서 겹친다. */
    @Test
    void neverReportsASearchInProgressForAnAccountThatGotNoPlace() throws Exception {
        InstantSearchGuard guard = guard(1);
        guard.enter(caller);
        UUID other = UUID.randomUUID();
        Logger logger = (Logger) LoggerFactory.getLogger(InstantSearchGuard.class);
        Level level = logger.getLevel();
        logger.setLevel(Level.OFF);
        Queue<ErrorCode> refusals = new ConcurrentLinkedQueue<>();
        try (ExecutorService requests = Executors.newFixedThreadPool(8)) {
            for (int thread = 0; thread < 8; thread++) {
                requests.submit(() -> {
                    for (int attempt = 0; attempt < 20_000; attempt++) {
                        try {
                            guard.enter(other);
                        } catch (BusinessException refused) {
                            refusals.add(refused.getErrorCode());
                        }
                    }
                });
            }
        } finally {
            logger.setLevel(level);
        }

        assertThat(refusals).hasSize(160_000).containsOnly(ErrorCode.RECOMMENDATION_UNAVAILABLE);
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
        return new InstantSearchGuard(new InstantSearchProperties(maxConcurrent, ""));
    }

    private static void assertRefused(Runnable entering, ErrorCode code, Long retryAfterSeconds) {
        assertThatThrownBy(entering::run).isInstanceOfSatisfying(BusinessException.class, refused -> {
            assertThat(refused.getErrorCode()).isEqualTo(code);
            assertThat(refused.getRetryAfterSeconds()).isEqualTo(retryAfterSeconds);
        });
    }
}
