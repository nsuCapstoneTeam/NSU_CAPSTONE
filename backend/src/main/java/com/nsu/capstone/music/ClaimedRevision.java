package com.nsu.capstone.music;

import java.util.Optional;
import java.util.UUID;

/** 점유 트랜잭션에서 읽은 값. {@code attempts}는 점유 때까지 실패로 센 수다. 시도 동안 바뀌지 않는다(ADR music_upload/06 §3). */
record ClaimedRevision(
        RevisionRef ref,
        UUID artistId,
        ObjectKey key,
        Sha256 sha256,
        long sizeBytes,
        Optional<Sha256> profile,
        Optional<AttemptPolicy.AiVerdict> verdict,
        int attempts,
        UUID leaseToken) {}
