package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 도면 표와 삭제 대기열의 SQL(ADR event_stage_plan/00 D7·D8). */
class StagePlanTableIntegrationTest extends StagePlanIntegrationTestBase {

    @Autowired
    StagePlanTable table;

    @Test
    void 처음_저장하면_옛_키가_없고_조회하면_키와_크기가_나온다() throws Exception {
        UUID eventId = newEvent();
        String key = newKey();

        assertThat(table.save(eventId, key, 1234)).isEmpty();

        assertThat(table.find(eventId)).hasValue(new StoredStagePlan(key, 1234));
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 교체하면_옛_키를_돌려주고_트리거가_대기열에_넣는다() throws Exception {
        UUID eventId = newEvent();
        String first = newKey();
        String second = newKey();
        table.save(eventId, first, 10);

        assertThat(table.save(eventId, second, 20)).hasValue(first);

        assertThat(table.find(eventId)).hasValue(new StoredStagePlan(second, 20));
        assertThat(queuedKeys()).containsExactly(first);
    }

    @Test
    void 지우면_키를_돌려주고_대기열에_넣는다_도면이_없으면_빈_값이다() throws Exception {
        UUID eventId = newEvent();
        String key = newKey();
        table.save(eventId, key, 10);

        assertThat(table.remove(eventId)).hasValue(key);
        assertThat(table.remove(eventId)).isEmpty();

        assertThat(table.find(eventId)).isEmpty();
        assertThat(queuedKeys()).containsExactly(key);
    }

    @Test
    void 의도를_적고_정리_작업이_빌리기_전에는_되돌릴_수_있다() {
        String key = newKey();
        table.recordIntent(key, Duration.ofMinutes(15));

        assertThat(queuedKeys()).containsExactly(key);
        assertThat(table.reclaimIntent(key)).isTrue();
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 정리_작업이_먼저_빌린_의도는_되돌릴_수_없다() {
        String key = newKey();
        jdbcTemplate.update(
                "INSERT INTO event_stage_plan_deletions (object_key, due_at) VALUES (?, now() - INTERVAL '1 second')",
                key);
        assertThat(table.claimDue()).extracting(ClaimedDeletion::objectKey).containsExactly(key);

        assertThat(table.reclaimIntent(key)).isFalse();
        assertThat(queuedKeys()).containsExactly(key);
    }
}
