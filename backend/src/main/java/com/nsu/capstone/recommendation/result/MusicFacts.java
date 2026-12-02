package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.music.domain.RightsBasis;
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
        Instant artistActivatedAt) {}
