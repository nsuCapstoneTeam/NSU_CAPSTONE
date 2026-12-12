package com.nsu.capstone.stageplan;

import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.application.EventAccess.Operation;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Visibility;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 도면을 읽는다. 행사 판정과 도면 조회는 한 시점으로 읽고, 서명은 트랜잭션 밖에서 한다(ADR event_stage_plan/00 D9). */
@Slf4j
@Component
class StagePlanReader {

    private final EventAccess access;
    private final StagePlanTable table;
    private final StagePlanSigner signer;
    private final StagePlanProperties properties;
    private final TransactionTemplate snapshot;

    StagePlanReader(
            EventAccess access,
            StagePlanTable table,
            StagePlanSigner signer,
            StagePlanProperties properties,
            PlatformTransactionManager transactionManager) {
        this.access = access;
        this.table = table;
        this.signer = signer;
        this.properties = properties;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
    }

    StagePlanResponse read(UUID eventId, UUID viewerId) {
        Optional<StoredStagePlan> stored = snapshot.execute(status -> {
            Event event = access.load(eventId, viewerId, Operation.VIEW);
            if (event.getVisibility() == Visibility.PRIVATE
                    && !event.getEventPartnerId().equals(viewerId)) {
                // 비공개 행사를 누가 열었는지 남긴다. 뜻은 열람 허가이고 응답 전송 성공은 아니다
                log.info("PRIVATE 행사 열람을 허용했다: eventId={}, viewerId={}", event.getId(), viewerId);
            }
            return table.find(eventId);
        });
        return stored.map(plan -> StagePlanResponse.of(plan.byteSize(), urlOf(plan.objectKey())))
                .orElseGet(StagePlanResponse::none);
    }

    private StagePlanUrl urlOf(String objectKey) {
        if (!properties.storage().enabled()) {
            return null;
        }
        return signer.sign(objectKey).orElse(null);
    }
}
