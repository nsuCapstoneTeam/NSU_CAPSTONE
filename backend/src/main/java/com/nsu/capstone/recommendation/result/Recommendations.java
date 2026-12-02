package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.Keyphrase;
import com.nsu.capstone.event.recommendation.EventRecommendationInputService;
import com.nsu.capstone.event.recommendation.EventSnapshot;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 추천 결과 모듈의 유일한 진입점. 트랜잭션 경계가 이 파일에 보인다. */
@Service
@RequiredArgsConstructor
class Recommendations {

    private final EventRecommendationInputService eventInputs;
    private final GenerationQuota quota;
    private final ResultTable results;
    private final RecommendationViews views;
    private final UuidV7Generator ids;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    /** 추천을 만들어 저장하고 응답 시점의 값으로 돌려준다(02 §1). */
    RecommendationView generate(UUID eventId, UUID callerId) {
        EventSnapshot snapshot = eventInputs.snapshotForRecommendation(eventId, callerId);
        quota.check(callerId, eventId);
        Keyphrase keyphrase = Keyphrase.of(snapshot.conditions());
        ResultDraft draft = new ResultDraft(
                ids.generate(),
                eventId,
                callerId,
                snapshot.conditions(),
                keyphrase.text(),
                keyphrase.mappingVersion(),
                snapshot.fingerprint(),
                Ranking.empty());
        return views.assemble(save(draft), callerId);
    }

    private StoredResult save(ResultDraft draft) {
        return new TransactionTemplate(transactions).execute(status -> results.insert(draft, clock.instant()));
    }
}
