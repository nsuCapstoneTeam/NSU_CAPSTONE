package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventFingerprint;
import java.util.UUID;

/** 저장할 값 전부(02 §4.1). 모두 같은 snapshot에서 나왔다. 만든 시각은 저장 트랜잭션이 정한다. */
record ResultDraft(
        UUID id,
        UUID eventId,
        UUID requestedBy,
        MusicConditions conditions,
        String keyphrase,
        int mappingVersion,
        EventFingerprint fingerprint,
        Ranking ranking) {

    ResultDraft withRanking(Ranking replaced) {
        return new ResultDraft(id, eventId, requestedBy, conditions, keyphrase, mappingVersion, fingerprint, replaced);
    }
}
