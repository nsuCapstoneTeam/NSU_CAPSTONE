package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.Keyphrase;
import com.nsu.capstone.event.recommendation.EventRecommendationInputService;
import com.nsu.capstone.event.recommendation.EventSnapshot;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.recommendation.eligibility.application.EligibilityFilter;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.time.Clock;
import java.util.List;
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
    private final MusicCatalog catalog;
    private final EligibilityFilter eligibility;
    private final MappingGate mappingGate;
    private final AiMusicSearch aiSearch;
    private final ResultTable results;
    private final RecommendationViews views;
    private final UuidV7Generator ids;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    /** 추천을 만들어 저장하고 응답 시점의 값으로 돌려준다(02 §1). */
    RecommendationView generate(UUID eventId, UUID callerId) {
        EventSnapshot snapshot = eventInputs.snapshotForRecommendation(eventId, callerId);
        quota.check(callerId, eventId);
        List<EligibleMusic> eligible = eligibility.filter(snapshot.eligibility(), catalog.activeCandidates());
        Keyphrase keyphrase = Keyphrase.of(snapshot.conditions());
        ResultDraft draft = new ResultDraft(
                ids.generate(),
                eventId,
                callerId,
                snapshot.conditions(),
                keyphrase.text(),
                keyphrase.mappingVersion(),
                snapshot.fingerprint(),
                rank(keyphrase, eligible));
        return views.assemble(save(draft), callerId);
    }

    /** 통과한 곡이 없으면 AI를 부르지 않는다. */
    private Ranking rank(Keyphrase keyphrase, List<EligibleMusic> eligible) {
        if (eligible.isEmpty()) {
            return Ranking.empty();
        }
        requireDistinctSongs(eligible);
        SearchQuery query = mappingGate
                .admit(keyphrase)
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        return aiSearch.search(query, eligible, limit -> true);
    }

    /** 곡 읽기의 결함이다. 그대로 보내면 AI 응답 검사가 엉뚱한 원인으로 실패한다. */
    private static void requireDistinctSongs(List<EligibleMusic> eligible) {
        if (eligible.stream().map(EligibleMusic::musicId).distinct().count() != eligible.size()) {
            throw new IllegalStateException("추천 후보에 같은 곡이 두 번 있다");
        }
    }

    private StoredResult save(ResultDraft draft) {
        return new TransactionTemplate(transactions).execute(status -> results.insert(draft, clock.instant()));
    }
}
