package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import java.util.List;

/** 커밋된 결과의 한 곡. */
record StoredItem(int rank, MusicRevision revision, double similarity, List<EligibilityCondition> passedConditions) {}
