package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * 도면을 올리는 요청 수를 묶는다. 자리는 디코딩 자리보다 먼저 잡고, 저장소 PUT이 끝날 때까지 쥔다. 정규화한 JPEG와 저장소
 * 호출을 서버 전체에서 몇 개로 묶는다(ADR event_stage_plan/00 D4).
 */
@Slf4j
class UploadSlots {

    private final Semaphore slots;
    private final Duration maxWait;

    UploadSlots(int slots, Duration maxWait) {
        this.slots = new Semaphore(slots, true);
        this.maxWait = maxWait;
    }

    <T> T within(ErrorCode busyError, Supplier<T> work) {
        acquire(busyError);
        try {
            return work.get();
        } finally {
            slots.release();
        }
    }

    private void acquire(ErrorCode busyError) {
        try {
            if (slots.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        log.warn("무대 도면 올리기 자리가 {} 안에 비지 않았다", maxWait);
        throw new BusinessException(busyError);
    }
}
