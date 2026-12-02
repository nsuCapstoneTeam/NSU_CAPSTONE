package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.recommendation.EventRecommendationInputService;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 응답에 필요한 현재 값을 읽어 {@link RecommendationView#of}에 넘긴다. 생성과 다시 보기가 같이 쓴다. */
@Component
@RequiredArgsConstructor
class RecommendationViews {

    private final EventRecommendationInputService eventInputs;
    private final Clock clock;

    RecommendationView assemble(StoredResult saved, UUID callerId) {
        CurrentFacts now = new CurrentFacts(
                eventInputs.currentFingerprint(saved.eventId(), callerId),
                Map.of(),
                Set.of(),
                Map.of(),
                Map.of(),
                clock.instant());
        return RecommendationView.of(saved, now);
    }
}
