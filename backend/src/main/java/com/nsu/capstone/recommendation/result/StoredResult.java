package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 커밋된 결과. items는 저장한 rank 순서다. */
record StoredResult(
        UUID id,
        UUID eventId,
        Instant createdAt,
        MusicConditions conditions,
        EventFingerprint fingerprint,
        int fingerprintVersion,
        List<StoredItem> items) {}
