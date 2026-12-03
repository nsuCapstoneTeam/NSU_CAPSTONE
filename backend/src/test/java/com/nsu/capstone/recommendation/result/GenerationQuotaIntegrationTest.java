package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 같은 행사 1분, 사용자당 하루 5회(02 §5.2). 시계의 처음 값은 2026-10-18 10:00(Asia/Seoul)이다. */
class GenerationQuotaIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    private GenerationQuota quota;

    @Autowired
    private ResultTable results;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void refusesTheSameEventWithinAMinuteOfItsLastResultAndTellsHowLongToWait() throws Exception {
        UUID eventId = event();
        stored(eventId, NOW);
        clock.set(NOW.plus(Duration.ofMillis(20_500)));

        assertRefused(eventId, 40);
    }

    @Test
    void refusesTheSixthResultOfASeoulDayUntilMidnight() throws Exception {
        UUID eventId = event();
        for (int hoursAgo = 5; hoursAgo >= 1; hoursAgo--) {
            stored(eventId, NOW.minus(Duration.ofHours(hoursAgo)));
        }

        assertRefused(eventId, Duration.ofHours(14).toSeconds());
    }

    @Test
    void refusesAgainInsideTheSaveTransaction() throws Exception {
        UUID eventId = event();
        stored(eventId, NOW);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager)
                        .executeWithoutResult(status -> quota.recheckInTransaction(partner.getId(), eventId)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        refused -> assertThat(refused.getRetryAfterSeconds()).isEqualTo(60));
    }

    /** 서로 다른 행사의 두 저장이 같은 순간에 횟수를 세면 둘 다 통과한다. 같은 요청자의 재확인은 줄을 선다. */
    @Test
    void letsOnlyOneOfTwoConcurrentSavesTakeTheLastTurnOfTheDay() throws Exception {
        UUID first = event();
        UUID second = event();
        for (int hoursAgo = 4; hoursAgo >= 1; hoursAgo--) {
            stored(first, NOW.minus(Duration.ofHours(hoursAgo)));
        }
        CountDownLatch firstCounted = new CountDownLatch(1);
        CountDownLatch firstMayInsert = new CountDownLatch(1);
        try (ExecutorService saves = Executors.newFixedThreadPool(2)) {
            Future<?> winner = saves.submit(() -> save(second, () -> {
                firstCounted.countDown();
                await(firstMayInsert);
            }));
            assertThat(firstCounted.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> loser = saves.submit(() -> save(first, () -> {}));
            waitUntilBlockedOrDone(loser);
            firstMayInsert.countDown();

            winner.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> loser.get(10, TimeUnit.SECONDS))
                    .cause()
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            refused -> assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        }
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM recommendation_results", Integer.class))
                .isEqualTo(5);
    }

    /** 저장 트랜잭션처럼 재확인한 뒤 저장한다. */
    private void save(UUID eventId, Runnable beforeInsert) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            quota.recheckInTransaction(partner.getId(), eventId);
            beforeInsert.run();
            results.insert(draft(eventId), NOW);
        });
    }

    private void waitUntilBlockedOrDone(Future<?> save) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!save.isDone() && waitingAdvisoryLocks() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
    }

    private int waitingAdvisoryLocks() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted", Integer.class);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("신호를 기다리다 시간이 지났다");
            }
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    private void assertRefused(UUID eventId, long retryAfterSeconds) {
        assertThatThrownBy(() -> quota.check(partner.getId(), eventId))
                .isInstanceOfSatisfying(BusinessException.class, refused -> {
                    assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
                    assertThat(refused.getRetryAfterSeconds()).isEqualTo(retryAfterSeconds);
                });
    }

    private UUID event() throws Exception {
        return UUID.fromString(registeredId(validBody()));
    }

    /** 곡이 없는 결과 한 건을 그 시각에 만든 것으로 저장한다. */
    private void stored(UUID eventId, Instant createdAt) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> results.insert(draft(eventId), createdAt));
    }

    private ResultDraft draft(UUID eventId) {
        return new ResultDraft(
                uuidV7Generator.generate(),
                eventId,
                partner.getId(),
                new MusicConditions(EventType.CONCERT, List.of(Genre.POP), null, null, null),
                "a concert song",
                1,
                new EventFingerprint("a".repeat(64)),
                Ranking.empty());
    }
}
