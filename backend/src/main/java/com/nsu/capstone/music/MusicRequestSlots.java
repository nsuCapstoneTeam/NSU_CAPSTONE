package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** 서버마다 두는 동시 처리 자리(ADR music_upload/04 §5). 파싱 자리는 업로드와 등록 정보 제출이, 쓰기 허가는 {@code MusicTransactions}가 쓴다. */
class MusicRequestSlots {

    private final Semaphore parseSlots;

    private final Duration parseSlotWait;

    private final Semaphore writePermits;

    MusicRequestSlots(int parseSlots, Duration parseSlotWait, int writePermits) {
        this.parseSlots = new Semaphore(parseSlots, true);
        this.parseSlotWait = parseSlotWait;
        this.writePermits = new Semaphore(writePermits, true);
    }

    /** 첫 파트를 읽기 전에 잡는다. Tomcat 임시 파일 합계를 자리 수로 묶는다. */
    Slot parseSlot(ErrorCode unavailable) {
        return acquire(parseSlots, parseSlotWait, unavailable);
    }

    /** {@code MusicTransactions.write}만 부른다. 트랜잭션 동안 잡아 곡 쓰기가 동시에 잡는 DB 연결 수를 묶는다. */
    Slot writePermit(Deadline deadline, ErrorCode busy) {
        return acquire(writePermits, Duration.ofMillis(deadline.remainingMillis()), busy);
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
