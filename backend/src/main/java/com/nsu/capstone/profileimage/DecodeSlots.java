package com.nsu.capstone.profileimage;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/** 서버마다 두는 디코딩 자리. 임시 파일과 펼친 픽셀의 합계를 자리 수에 묶는다(ADR profile_image/00 D4). */
@Slf4j
class DecodeSlots {

    private final Semaphore slots;
    private final Duration maxWait;

    DecodeSlots(int slots, Duration maxWait) {
        this.slots = new Semaphore(slots, true);
        this.maxWait = maxWait;
    }

    <T> T within(Supplier<T> work) {
        acquire();
        try {
            return work.get();
        } finally {
            slots.release();
        }
    }

    private void acquire() {
        try {
            if (slots.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        log.warn("프로필 이미지 디코딩 자리가 {} 안에 비지 않았다", maxWait);
        throw new BusinessException(ErrorCode.PROFILE_IMAGE_BUSY);
    }
}
