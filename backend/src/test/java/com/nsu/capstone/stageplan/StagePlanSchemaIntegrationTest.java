package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 무대 도면 표의 모양(ADR event_stage_plan/00 "표 V39"). */
class StagePlanSchemaIntegrationTest extends StagePlanIntegrationTestBase {

    private static final String KEY = "private/event-stage-plans/0b0f3c1e-7d0a-4c55-9a53-2f6f0e0c9a11";

    @Test
    void 도면_표와_삭제_대기열_표가_있다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'"
                                + " AND table_name LIKE 'event\\_stage\\_plan%'",
                        String.class))
                .containsExactlyInAnyOrderElementsOf(List.of("event_stage_plans", "event_stage_plan_deletions"));
    }

    @ParameterizedTest(name = "{0} {1}바이트")
    @CsvSource({
        "private/profile-images/0b0f3c1e-7d0a-4c55-9a53-2f6f0e0c9a11, 1",
        "private/event-stage-plans/not-a-uuid, 1",
        KEY + ", 0",
        KEY + ", 10485761",
    })
    void 키_형식과_크기를_벗어난_도면_행은_DB가_거절한다(String key, int byteSize) throws Exception {
        UUID eventId = newEvent();

        assertCheckViolation(() -> jdbcTemplate.update(
                "INSERT INTO event_stage_plans (event_id, object_key, byte_size, updated_at) VALUES (?, ?, ?, now())",
                eventId,
                key,
                byteSize));
    }

    @Test
    void 열_MiB_크기와_올바른_키의_도면_행은_받는다() throws Exception {
        UUID eventId = newEvent();

        jdbcTemplate.update(
                "INSERT INTO event_stage_plans (event_id, object_key, byte_size, updated_at) VALUES (?, ?, 10485760, now())",
                eventId,
                KEY);

        assertThat(planKeys(eventId)).containsExactly(KEY);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO event_stage_plan_deletions (object_key, due_at) VALUES ('private/profile-images/x', now())",
                "INSERT INTO event_stage_plan_deletions (object_key, due_at, attempts) VALUES ('" + KEY
                        + "', now(), -1)"
            })
    void 키_형식과_시도_횟수를_벗어난_대기열_행은_DB가_거절한다(String sql) {
        assertCheckViolation(() -> jdbcTemplate.update(sql));
    }

    /** 새 함수가 search_path 고정을 빠뜨리면 여기서 걸린다. */
    @Test
    void 도면_트리거_함수는_모두_search_path를_고정한다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT p.proname || ' ' || coalesce(array_to_string(p.proconfig, ';'), '')"
                                + " FROM pg_proc p WHERE p.proname LIKE 'event\\_stage\\_plans%'",
                        String.class))
                .containsExactlyInAnyOrder(
                        "event_stage_plans_require_live_event search_path=pg_catalog, pg_temp",
                        "event_stage_plans_keep_event search_path=pg_catalog, pg_temp",
                        "event_stage_plans_enqueue_old_object search_path=pg_catalog, pg_temp",
                        "event_stage_plans_erase_on_event_delete search_path=pg_catalog, pg_temp");
    }

    private static void assertCheckViolation(org.assertj.core.api.ThrowableAssert.ThrowingCallable insert) {
        assertThatThrownBy(insert)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
    }
}
