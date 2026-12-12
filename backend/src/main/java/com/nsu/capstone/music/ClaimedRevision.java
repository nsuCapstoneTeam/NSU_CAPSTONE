package com.nsu.capstone.music;

import java.util.Optional;
import java.util.UUID;

/**
 * 점유 트랜잭션에서 읽은 값. {@code attempts}는 점유 때까지 실패로 센 수다. 시도 동안 바뀌지 않는다(ADR music_upload/06 §3). {@code leaseEnd}는
 * 점유 문장이 돌려준 남은 lease 시간(DB 시각)을 점유한 순간 메모리 기한으로 바꾼 것이라 앱과 DB의 시계가 달라도 점유 밖으로 나가지 않는다.
 */
record ClaimedRevision(
        RevisionRef ref,
        UUID artistId,
        ObjectKey key,
        Sha256 sha256,
        long sizeBytes,
        Optional<Sha256> profile,
        Optional<AttemptPolicy.AiVerdict> verdict,
        int attempts,
        UUID leaseToken,
        Deadline leaseEnd) {}
