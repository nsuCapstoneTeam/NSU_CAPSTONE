package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.withdrawal.AccountWithdrawalIntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 탈퇴가 행사를 지울 때 무대 도면 행과 저장소 객체도 파기한다(ADR event_stage_plan/00 D7·N7, authentication/02 D4). */
class StagePlanWithdrawalIntegrationTest extends AccountWithdrawalIntegrationTestBase {

    @Autowired
    private StagePlanSweeper sweeper;

    // 저장소 컨테이너와 설정은 도면 저장소 테스트와 같은 것을 쓴다
    @DynamicPropertySource
    static void enableStorage(DynamicPropertyRegistry registry) {
        StagePlanStorageIntegrationTestBase.storage(registry);
    }

    @BeforeEach
    void useStorageCredentials() {
        StagePlanStorageIntegrationTestBase.useFakeCredentials();
    }

    /** 탈퇴 테스트 베이스는 도면 표를 비우지 않으므로(N7) 이 테스트가 두 표와 버킷을 스스로 비운다. */
    @AfterEach
    void clearStagePlans() {
        jdbcTemplate.update("DELETE FROM event_stage_plans");
        jdbcTemplate.update("DELETE FROM event_stage_plan_deletions");
        StagePlanStorageIntegrationTestBase.storedKeys()
                .forEach(key -> StagePlanStorageIntegrationTestBase.S3.deleteObject(
                        request -> request.bucket(StagePlanStorageIntegrationTestBase.BUCKET)
                                .key(key)));
    }

    @Test
    void 탈퇴하면_행사의_도면_행을_지우고_객체_키를_삭제_대기열에_넣는다() {
        User owner = eventPartner("owner@example.com");
        UUID event = event(owner, null);
        String key = storedPlan(event);

        withdraw(owner.getId());

        assertThat(planRows(event)).isZero();
        assertThat(queuedKeys()).containsExactly(key);
    }

    @Test
    void 정리_작업이_탈퇴로_대기열에_들어간_객체를_저장소에서_지운다() {
        User owner = eventPartner("owner@example.com");
        String key = storedPlan(event(owner, null));
        withdraw(owner.getId());
        assertThat(StagePlanStorageIntegrationTestBase.storedKeys()).containsExactly(key);

        sweeper.sweep();

        assertThat(StagePlanStorageIntegrationTestBase.storedKeys()).isEmpty();
    }

    @Test
    void 이미_지운_행사가_있어도_탈퇴가_오류_없이_끝나고_지운_시각을_지키며_살아_있는_행사의_도면만_지운다() {
        User owner = eventPartner("owner@example.com");
        UUID deleted = event(owner, "2026-10-01 00:00:00+09");
        UUID live = event(owner, null);
        String key = storedPlan(live);

        assertThat(withdraw(owner.getId())).isEqualTo("WITHDRAWN");

        assertThat(planRows(live)).isZero();
        assertThat(queuedKeys()).containsExactly(key);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at = '2026-10-01 00:00:00+09' FROM events WHERE id = ?",
                        Boolean.class,
                        deleted))
                .isTrue();
    }

    private User eventPartner(String email) {
        User owner = newUser(UserRole.EVENT_PARTNER, email);
        loginData(owner);
        return owner;
    }

    /** 도면 행과 저장소 객체를 함께 만든다. */
    private String storedPlan(UUID eventId) {
        String key = "private/event-stage-plans/" + UUID.randomUUID();
        StagePlanStorageIntegrationTestBase.store(key);
        jdbcTemplate.update(
                "INSERT INTO event_stage_plans (event_id, object_key, byte_size, updated_at) VALUES (?, ?, 1, now())",
                eventId,
                key);
        return key;
    }

    private long planRows(UUID eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM event_stage_plans WHERE event_id = ?", Long.class, eventId);
    }

    private List<String> queuedKeys() {
        return jdbcTemplate.queryForList("SELECT object_key FROM event_stage_plan_deletions", String.class);
    }
}
