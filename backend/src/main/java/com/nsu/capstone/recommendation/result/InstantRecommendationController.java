package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 검색창 즉시 추천 API(02 §8). */
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InstantRecommendationController {

    private final Recommendations recommendations;

    @PostMapping("/api/v1/instant-recommendations")
    @PreAuthorize("hasRole('EVENT_PARTNER')")
    @UserRequestLimit(RequestBudget.INSTANT_RECOMMENDATION)
    public InstantRecommendationResponse searchInstant(
            @AuthenticationPrincipal Jwt jwt, @RequestBody InstantRecommendationRequest request) {
        MusicConditions conditions = request.toConditions();
        return InstantRecommendationResponse.of(recommendations.search(conditions, UUID.fromString(jwt.getSubject())));
    }
}
