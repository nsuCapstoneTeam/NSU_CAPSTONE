package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.application.EventService;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;

/** 지우기(계약 20 §4, ADR event_stage_plan/00 D7). */
class StagePlanDeleteIntegrationTest extends StagePlanUploadTestBase {

    @Autowired
    EventService eventService;

    @Autowired
    DataSource dataSource;

    @Test
    void 지우면_204이고_행과_객체가_사라지며_키는_지운_표시로_대기열에_남는다() throws Exception {
        UUID eventId = newEvent();
        upload(partner, eventId.toString(), photo(64, 64));
        String key = planKeys(eventId).getFirst();

        ResponseEntity<String> response = remove(partner, eventId.toString());

        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(planKeys(eventId)).isEmpty();
        assertThat(storedKeys()).isEmpty();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM event_stage_plan_deletions WHERE deleted_at IS NOT NULL", String.class))
                .containsExactly(key);
    }

    @Test
    void 도면이_없어도_204다() throws Exception {
        UUID eventId = newEvent();

        assertThat(remove(partner, eventId.toString()).getStatusCode().value()).isEqualTo(204);
    }

    @Test
    void 취소했거나_시작한_행사의_도면도_지울_수_있다() throws Exception {
        UUID cancelled = newEvent();
        insertPlan(cancelled);
        eventService.cancel(cancelled, partner.getId());
        UUID started = newEvent();
        insertPlan(started);
        clock.set(Instant.parse("2026-11-06T10:00:00Z"));

        assertThat(remove(partner, cancelled.toString()).getStatusCode().value())
                .isEqualTo(204);
        assertThat(remove(partner, started.toString()).getStatusCode().value()).isEqualTo(204);
        assertThat(planKeys(cancelled)).isEmpty();
        assertThat(planKeys(started)).isEmpty();
    }

    @Test
    void 남의_행사는_403이고_없는_행사는_404이며_형식이_틀린_id는_400이고_도면은_그대로다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");

        ResponseEntity<String> others = remove(stranger, eventId.toString());
        ResponseEntity<String> missing = remove(partner, UUID.randomUUID().toString());
        ResponseEntity<String> malformed = remove(partner, "not-a-uuid");

        assertThat(others.getStatusCode().value()).isEqualTo(403);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(malformed.getStatusCode().value()).isEqualTo(400);
        assertThat(malformed.getBody()).contains("INVALID_EVENT_ID");
        assertThat(planKeys(eventId)).containsExactly(key);
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 다른_연결이_행사_행을_잡고_있으면_3초_뒤_BUSY다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("SELECT 1 FROM events WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, eventId);
                lock.executeQuery();

                long start = System.nanoTime();
                ResponseEntity<String> response = remove(partner, eventId.toString());

                assertThat(Duration.ofNanos(System.nanoTime() - start))
                        .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
                assertThat(response.getStatusCode().value()).isEqualTo(503);
                assertThat(response.getBody()).contains("STAGE_PLAN_BUSY");
            } finally {
                holder.rollback();
            }
        }
        assertThat(planKeys(eventId)).containsExactly(key);
    }
}
