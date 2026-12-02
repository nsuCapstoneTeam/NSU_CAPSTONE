package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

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
                .isInstanceOfSatisfying(BusinessException.class, refused -> assertThat(refused.getRetryAfterSeconds())
                        .isEqualTo(60));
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
        ResultDraft draft = new ResultDraft(
                uuidV7Generator.generate(),
                eventId,
                partner.getId(),
                new MusicConditions(EventType.CONCERT, List.of(Genre.POP), null, null, null),
                "a concert song",
                1,
                new EventFingerprint("a".repeat(64)),
                Ranking.empty());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> results.insert(draft, createdAt));
    }
}
