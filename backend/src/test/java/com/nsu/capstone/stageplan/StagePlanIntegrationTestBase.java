package com.nsu.capstone.stageplan;

import com.nsu.capstone.event.EventIntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;

/** 도면 표와 삭제 대기열을 쓰는 통합 테스트의 바탕. 표를 스스로 비운다(ADR event_stage_plan/00 N7). */
abstract class StagePlanIntegrationTestBase extends EventIntegrationTestBase {

    @AfterEach
    void deleteStagePlans() {
        jdbcTemplate.update("DELETE FROM event_stage_plans");
        jdbcTemplate.update("DELETE FROM event_stage_plan_deletions");
    }

    static String newKey() {
        return "private/event-stage-plans/" + UUID.randomUUID();
    }

    /** 등록한 행사의 id. 도면 행은 만들지 않는다. */
    UUID newEvent() throws Exception {
        return UUID.fromString(registeredId(validBody()));
    }

    String insertPlan(UUID eventId) {
        String key = newKey();
        jdbcTemplate.update(
                "INSERT INTO event_stage_plans (event_id, object_key, byte_size, updated_at) VALUES (?, ?, 1, now())",
                eventId,
                key);
        return key;
    }

    List<String> planKeys(UUID eventId) {
        return jdbcTemplate.queryForList(
                "SELECT object_key FROM event_stage_plans WHERE event_id = ?", String.class, eventId);
    }

    List<String> queuedKeys() {
        return jdbcTemplate.queryForList("SELECT object_key FROM event_stage_plan_deletions", String.class);
    }
}
