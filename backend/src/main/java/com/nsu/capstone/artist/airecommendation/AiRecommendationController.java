package com.nsu.capstone.artist.airecommendation;

import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('ARTIST')")
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(
        responseCode = "403",
        description = "ACCESS_DENIED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "AI 추천 설정")
@RequiredArgsConstructor
public class AiRecommendationController {

    private static final String PATH = "/api/v1/me/ai-recommendation";

    private final AiRecommendationSettings settings;

    @GetMapping(PATH)
    @ApiResponse(responseCode = "200")
    public AiRecommendationResponse get(@AuthenticationPrincipal Jwt jwt) {
        return AiRecommendationResponse.of(settings.get(UUID.fromString(jwt.getSubject())));
    }

    @PutMapping(PATH)
    @UserRequestLimit(RequestBudget.PROFILE)
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR, REQUIRED_TERMS_NOT_AGREED. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "AI_RECOMMENDATION_STATE_CHANGED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "AI_RECOMMENDATION_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public AiRecommendationResponse turnOn(
            @AuthenticationPrincipal Jwt jwt, @RequestBody AiRecommendationRequest request) {
        return AiRecommendationResponse.of(settings.turnOn(UUID.fromString(jwt.getSubject()), request));
    }

    @DeleteMapping(PATH)
    @UserRequestLimit(RequestBudget.PROFILE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "503",
            description = "AI_RECOMMENDATION_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void turnOff(@AuthenticationPrincipal Jwt jwt) {
        settings.turnOff(UUID.fromString(jwt.getSubject()));
    }
}
