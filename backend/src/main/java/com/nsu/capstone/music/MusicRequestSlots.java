package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** 서버마다 두는 동시 처리 자리(ADR music_upload/04 §5). 업로드와 등록 정보 제출이 같이 쓴다. */
class MusicRequestSlots {

    private final Semaphore parseSlots;

    private final Duration parseSlotWait;

    MusicRequestSlots(int parseSlots, Duration parseSlotWait) {
        this.parseSlots = new Semaphore(parseSlots, true);
        this.parseSlotWait = parseSlotWait;
    }

    /** 첫 파트를 읽기 전에 잡는다. Tomcat 임시 파일 합계를 자리 수로 묶는다. */
    Slot parseSlot(ErrorCode unavailable) {
        return acquire(parseSlots, parseSlotWait, unavailable);
    }

    private static Slot acquire(Semaphore semaphore, Duration wait, ErrorCode unavailable) {
        try {
            if (!semaphore.tryAcquire(wait.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new BusinessException(unavailable);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(unavailable);
        }
        return semaphore::release;
    }

    /** 잡은 자리. 닫으면 돌려준다. */
    interface Slot extends AutoCloseable {

        @Override
        void close();
    }
}
