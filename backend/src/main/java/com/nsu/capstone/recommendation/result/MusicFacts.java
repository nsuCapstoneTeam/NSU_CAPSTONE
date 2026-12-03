package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;

/** 곡의 지금 상태. artistActivatedAt은 아티스트의 users.created_at이다(02 §3 활성화일). */
record MusicFacts(
        UUID musicId,
        UUID artistId,
        String title,
        boolean deleted,
        OptionalLong activeRevision,
        RightsBasis rightsBasis,
        boolean suspended,
        boolean artistRecommendationEnabled,
        Instant artistActivatedAt) {

    /** 삭제되지 않았고 현재 ACTIVE revision이 그 음원이다. */
    boolean isActiveAt(long audioRevision) {
        return !deleted && activeRevision.isPresent() && activeRevision.getAsLong() == audioRevision;
    }

    /** 계정·저작권 조건 판정에 넘기는 모양이다. 그 판정은 revision을 보지 않아, ACTIVE revision이 없으면 0을 넣는다. */
    MusicCandidate asCandidate() {
        return new MusicCandidate(musicId, activeRevision.orElse(0), artistId, rightsBasis, suspended);
    }
}
