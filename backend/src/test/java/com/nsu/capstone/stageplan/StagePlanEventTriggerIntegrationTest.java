package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.event.application.EventService;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 행사 삭제·하드 삭제·바꾸기와 도면 행의 짝(ADR event_stage_plan/00 D7, 테스트 기준 E1~E5). */
class StagePlanEventTriggerIntegrationTest extends StagePlanIntegrationTestBase {

    @Autowired
    EventService eventService;

    @Autowired
    DataSource dataSource;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Test
    void E1_행사를_지우면_도면_행이_지워지고_키가_삭제_대기열에_들어간다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);

        eventService.delete(eventId, partner.getId());

        assertThat(planKeys(eventId)).isEmpty();
        assertThat(queuedKeys()).containsExactly(key);
    }

    @Test
    void E1_행사_삭제를_롤백하면_도면_행도_대기열도_그대로다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);

        transactionTemplate.executeWithoutResult(status -> {
            eventService.delete(eventId, partner.getId());
            status.setRollbackOnly();
        });

        assertThat(planKeys(eventId)).containsExactly(key);
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void E2_REPEATABLE_READ에서_행사를_소프트_삭제하면_도면이_없어도_실패한다() throws Exception {
        UUID eventId = newEvent();

        assertThatThrownBy(() -> softDeleteIn(Connection.TRANSACTION_REPEATABLE_READ, eventId))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("READ COMMITTED")
                .hasMessageContaining("repeatable read")
                .hasMessageContaining("무대 도면 파기");
        assertThat(deletedAt(eventId)).isNull();
    }

    @Test
    void E2_READ_COMMITTED에서는_행사를_소프트_삭제할_수_있다() throws Exception {
        UUID eventId = newEvent();

        softDeleteIn(Connection.TRANSACTION_READ_COMMITTED, eventId);

        assertThat(deletedAt(eventId)).isNotNull();
    }

    @Test
    void E3_지운_행사에_도면_행을_직접_넣으면_실패한다() throws Exception {
        UUID eventId = newEvent();
        eventService.delete(eventId, partner.getId());

        assertThatThrownBy(() -> insertPlan(eventId))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThat(planKeys(eventId)).isEmpty();
    }

    @Test
    void E3_도면_행의_행사를_바꾸는_UPDATE는_실패한다() throws Exception {
        UUID eventId = newEvent();
        UUID other = newOtherEvent();
        String key = insertPlan(eventId);

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE event_stage_plans SET event_id = ? WHERE event_id = ?", other, eventId))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThat(planKeys(eventId)).containsExactly(key);
    }

    @Test
    void E4_행사를_하드_삭제하면_도면_행이_지워지고_키가_대기열에_들어간다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);

        jdbcTemplate.update("DELETE FROM events WHERE id = ?", eventId);

        assertThat(planKeys(eventId)).isEmpty();
        assertThat(queuedKeys()).containsExactly(key);
    }

    @Test
    void 도면_행을_직접_지우거나_키를_바꿔도_옛_키가_대기열에_들어간다() throws Exception {
        UUID deleted = newEvent();
        String deletedKey = insertPlan(deleted);
        UUID replaced = newOtherEvent();
        String oldKey = insertPlan(replaced);
        String newKey = newKey();

        jdbcTemplate.update("DELETE FROM event_stage_plans WHERE event_id = ?", deleted);
        jdbcTemplate.update("UPDATE event_stage_plans SET object_key = ? WHERE event_id = ?", newKey, replaced);

        assertThat(queuedKeys()).containsExactlyInAnyOrder(deletedKey, oldKey);
        assertThat(planKeys(replaced)).containsExactly(newKey);
    }

    @Test
    void E5_행사를_취소하거나_고쳐도_도면_행과_대기열은_그대로다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);

        eventService.cancel(eventId, partner.getId());
        // Hibernate가 하듯 deleted_at을 SET 목록에 넣어도 NULL → 값이 아니면 도면을 건드리지 않는다
        jdbcTemplate.update("UPDATE events SET deleted_at = deleted_at, name = name WHERE id = ?", eventId);

        assertThat(planKeys(eventId)).containsExactly(key);
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 이미_지운_행사를_다시_UPDATE해도_실패하지_않는다() throws Exception {
        UUID eventId = newEvent();
        eventService.delete(eventId, partner.getId());

        softDeleteIn(Connection.TRANSACTION_REPEATABLE_READ, eventId);

        assertThat(deletedAt(eventId)).isNotNull();
    }

    private UUID newOtherEvent() throws Exception {
        return newEvent();
    }

    private Object deletedAt(UUID eventId) {
        return jdbcTemplate.queryForObject("SELECT deleted_at FROM events WHERE id = ?", Object.class, eventId);
    }

    private void softDeleteIn(int isolation, UUID eventId) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(isolation);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(
                        "UPDATE events SET deleted_at = COALESCE(deleted_at, now()) WHERE id = '" + eventId + "'");
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }
    }
}
