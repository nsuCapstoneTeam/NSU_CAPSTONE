package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.profileimage.ProfileImages;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** 검색창 즉시 추천 API(02 §8). */
@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "추천")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InstantRecommendationController {

    private final Recommendations recommendations;
    private final ProfileImages profileImages;

    @PostMapping(path = "/api/v1/instant-recommendations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('EVENT_PARTNER')")
    @UserRequestLimit(RequestBudget.INSTANT_RECOMMENDATION)
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "415",
            description = "본문이 application/json이 아니면 code 없는 ProblemDetail",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "TOO_MANY_REQUESTS. 같은 계정의 즉시 추천이 진행 중일 때도 이 응답이다",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "RECOMMENDATION_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "504",
            description = "RECOMMENDATION_TIMEOUT",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public InstantRecommendationResponse searchInstant(
            @AuthenticationPrincipal Jwt jwt, @RequestBody InstantRecommendationRequest request) {
        MusicConditions conditions = request.toConditions();
        InstantResult result = recommendations.search(conditions, UUID.fromString(jwt.getSubject()));
        return InstantRecommendationResponse.of(
                result,
                profileImages.ofArtists(result.items().stream()
                        .map(shown -> shown.item().artistId())
                        .toList()));
    }

    /** 즉시 추천으로 받은 곡의 재생 주소(02 §8.6). 재생 표는 이 회원에게 이 곡을 보여 줬다는 증거다. */
    @GetMapping("/api/v1/instant-recommendations/music/{musicId}/audio-url")
    @PreAuthorize("hasRole('EVENT_PARTNER')")
    @UserRequestLimit(RequestBudget.AUDIO_URL)
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_MUSIC_ID, VALIDATION_ERROR(Playback-Token 헤더가 없거나 모양이 틀림)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "MUSIC_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "INSTANT_RECOMMENDATION_EXPIRED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "429",
            description = "TOO_MANY_REQUESTS",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "PLAYBACK_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public AudioUrlResponse audioUrl(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String musicId,
            @Parameter(required = true) @RequestHeader(value = "Playback-Token", required = false)
                    String playbackToken) {
        recommendations.requirePlayback();
        UUID music = RecommendationController.pathId(musicId, ErrorCode.INVALID_MUSIC_ID);
        PlaybackTokens.requireWellFormed(playbackToken);
        return AudioUrlResponse.of(
                recommendations.instantAudioUrl(music, playbackToken, UUID.fromString(jwt.getSubject())));
    }

    /** GET 처리기로 가는 HEAD는 본문 없이 한도·서명·재생 기록만 남기므로 405로 거절한다(02 §8.6). */
    @RequestMapping(path = "/api/v1/instant-recommendations/music/{musicId}/audio-url", method = RequestMethod.HEAD)
    @Operation(hidden = true)
    public void rejectHead() throws HttpRequestMethodNotSupportedException {
        throw new HttpRequestMethodNotSupportedException(RequestMethod.HEAD.name(), List.of(RequestMethod.GET.name()));
    }
}
