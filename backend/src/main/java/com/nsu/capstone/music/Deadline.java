package com.nsu.capstone.music;

import java.time.Duration;

/** 요청 하나의 곡 쓰기 대기 마감 시각. 쓰기 허가, 잠금, 재판정이 같이 쓴다(ADR music_upload/04 §5). */
record Deadline(long endNanos) {

    private static final long NANOS_PER_MILLI = Duration.ofMillis(1).toNanos();

    static Deadline in(Duration wait) {
        return new Deadline(System.nanoTime() + wait.toNanos());
    }

    /** 마감이 지났으면 0, 아니면 올림한 밀리초다. 내림하면 마감 전인데도 지난 것으로 본다(ADR music_upload/07 §5). */
    long remainingMillis() {
        return remainingMillis(System.nanoTime());
    }

    long remainingMillis(long nowNanos) {
        long remaining = endNanos - nowNanos;
        return remaining <= 0 ? 0 : Math.ceilDiv(remaining, NANOS_PER_MILLI);
    }
}
