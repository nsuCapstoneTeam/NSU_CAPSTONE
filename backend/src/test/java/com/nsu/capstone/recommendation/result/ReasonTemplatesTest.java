package com.nsu.capstone.recommendation.result;

import static com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition.ACCOUNT_ACTIVE;
import static com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition.COPYRIGHT_SATISFIED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReasonTemplatesTest {

    @Test
    void saysTheEventConditionsWereNotCheckedWhenOnlyAccountAndCopyrightPassed() {
        assertThat(ReasonTemplates.reasons(List.of(ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED)))
                .contains(new RecommendationView.Reason(
                        RecommendationView.ReasonItem.ELIGIBILITY, "계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다."));
    }
}
