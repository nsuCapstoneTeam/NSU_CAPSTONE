package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.image.NormalizedImage;
import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 도면 객체 저장소. S3 구현과 꺼짐 구현이 있다. 다시 그린 이미지만 받는다(ADR event_stage_plan/00 D3). */
interface StagePlanStore {

    /** 저장소 호출은 네트워크를 쓴다. 그동안 DB 연결을 잡지 않도록 트랜잭션 안에서는 부르지 않는다. */
    static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("무대 도면 저장소는 트랜잭션 밖에서만 부른다");
        }
    }

    /** Content-Type과 Cache-Control 메타데이터를 함께 쓴다. */
    void put(String objectKey, NormalizedImage image);

    /** 지운 객체가 이전 버전으로 남는 버킷이거나 확인하지 못하면 {@link IllegalStateException}을 던진다. */
    void requirePermanentDeletes();

    /** 저장소를 껐으면 빈 값이다. */
    Optional<SignedUrl> presign(String objectKey, Duration ttl);

    /**
     * @param objectKeys 한 번에 1,000개까지
     * @return 지워진(또는 원래 없던) 키. 지우지 못한 키는 빠진다
     */
    Set<String> deleteAll(Collection<String> objectKeys);
}
