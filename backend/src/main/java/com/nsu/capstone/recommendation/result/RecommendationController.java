package com.nsu.capstone.recommendation.result;

import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 추천 API(02). 역할과 소유자는 행사 snapshot이 판정해서 `@PreAuthorize`를 달지 않는다. */
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RecommendationController {

    private final Recommendations recommendations;

    @PostMapping("/api/v1/events/{eventId}/recommendations")
    @ResponseStatus(HttpStatus.CREATED)
    public RecommendationResponse generate(@AuthenticationPrincipal Jwt jwt, @PathVariable String eventId) {
        return RecommendationResponse.of(
                recommendations.generate(UUID.fromString(eventId), UUID.fromString(jwt.getSubject())));
    }
}
