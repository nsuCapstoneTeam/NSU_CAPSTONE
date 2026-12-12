package com.nsu.capstone.global.image;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * 서버 전체에서 동시에 파싱·디코딩하는 수를 묶는다. 프로필 이미지와 무대 도면이 함께 쓴다. 임시 파일과 펼친 픽셀의 합계를 자리 수에 묶는다(ADR
 * profile_image/00 D4, event_stage_plan/00 D5).
 */
@Slf4j
public class DecodeSlots {

    private final Semaphore slots;
    private final Duration maxWait;

    DecodeSlots(int slots, Duration maxWait) {
        this.slots = new Semaphore(slots, true);
        this.maxWait = maxWait;
    }

    /** @param busyError 자리가 비지 않았을 때 던질 오류. 호출한 기능이 정한다 */
    public <T> T within(ErrorCode busyError, Supplier<T> work) {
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
        log.warn("이미지 디코딩 자리가 {} 안에 비지 않았다", maxWait);
        throw new BusinessException(busyError);
    }
}
