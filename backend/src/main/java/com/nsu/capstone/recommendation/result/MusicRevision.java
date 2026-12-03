package com.nsu.capstone.recommendation.result;

import java.util.Objects;
import java.util.UUID;

/** 서버 사이의 곡 식별 쌍(서버 협의 015, 017 2026-12-01 확정 1). */
record MusicRevision(UUID musicId, long audioRevision) {

    MusicRevision {
        Objects.requireNonNull(musicId, "musicId");
        if (audioRevision < 1) {
            throw new IllegalArgumentException("audioRevision은 1 이상이어야 한다: " + audioRevision);
        }
    }
}
