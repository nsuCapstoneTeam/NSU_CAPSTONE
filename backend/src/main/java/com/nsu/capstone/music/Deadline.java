package com.nsu.capstone.music;

import java.time.Duration;

/** 요청 하나의 곡 쓰기 대기 마감 시각. 쓰기 허가, 잠금, 재판정이 같이 쓴다(ADR music_upload/04 §5). */
record Deadline(long endNanos) {

    static Deadline in(Duration wait) {
        return new Deadline(System.nanoTime() + wait.toNanos());
    }

    long remainingMillis() {
        return Duration.ofNanos(endNanos - System.nanoTime()).toMillis();
    }
}
