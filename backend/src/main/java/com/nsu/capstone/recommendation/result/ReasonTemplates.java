package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 추천 이유 문장(02 §2.4). 실제로 있는 값만 쓴다. TEMPO와 RHYTHM은 상세 정보가 생긴 뒤에 만든다. */
final class ReasonTemplates {

    private static final String SIMILARITY = "요청한 음악 조건과의 음악 유사도를 기준으로 추천한 곡입니다.";

    /** 행사 조건을 평가하지 않은 검색창 즉시 추천(02 §8.3)은 확인하지 않은 조건을 밝힌다. */
    private static final String WITHOUT_EVENT = "계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다.";

    /** 계정과 저작권 조건은 모든 곡에 참이라 문장에 넣지 않는다. */
    private static final Map<EligibilityCondition, String> SPOKEN = Map.of(
            EligibilityCondition.SCHEDULE_AVAILABLE, "일정",
            EligibilityCondition.REGION_REACHABLE, "지역",
            EligibilityCondition.BUDGET_WITHIN_RANGE, "예산",
            EligibilityCondition.PERFORMANCE_TYPE_MATCHED, "공연 형태");

    static List<RecommendationView.Reason> reasons(List<EligibilityCondition> passedConditions) {
        String passed = passedConditions.stream()
                .filter(SPOKEN::containsKey)
                .map(SPOKEN::get)
                .collect(Collectors.joining("·"));
        String eligibility = passed.isEmpty() ? WITHOUT_EVENT : passed + " 조건을 모두 통과했습니다.";
        return List.of(
                new RecommendationView.Reason(RecommendationView.ReasonItem.MUSIC_SIMILARITY, SIMILARITY),
                new RecommendationView.Reason(RecommendationView.ReasonItem.ELIGIBILITY, eligibility));
    }
}
