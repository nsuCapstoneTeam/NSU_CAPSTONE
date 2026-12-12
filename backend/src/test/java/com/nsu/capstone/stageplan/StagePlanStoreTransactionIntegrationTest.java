package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** DB 트랜잭션 안에서 저장소·서명을 부르지 않는다(spring-backend 규칙, ADR event_stage_plan/00 "원칙을 지키는 테스트"). */
class StagePlanStoreTransactionIntegrationTest extends StagePlanIntegrationTestBase {

    @Autowired
    StagePlanStore store;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Test
    void 트랜잭션_안에서_지우기를_부르면_예외다() {
        assertThatThrownBy(() -> inTransaction(() -> store.deleteAll(List.of(newKey()))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("트랜잭션 밖");
    }

    @Test
    void 트랜잭션_안에서_서명을_부르면_예외다() {
        assertThatThrownBy(() -> inTransaction(() -> store.presign(newKey(), Duration.ofMinutes(10))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("트랜잭션 밖");
    }

    @Test
    void 트랜잭션_밖에서는_예외가_아니다() {
        assertThat(store.deleteAll(List.of(newKey()))).isEmpty();
        assertThat(store.presign(newKey(), Duration.ofMinutes(10))).isEmpty();
    }

    private void inTransaction(Runnable work) {
        transactionTemplate.executeWithoutResult(status -> work.run());
    }
}
