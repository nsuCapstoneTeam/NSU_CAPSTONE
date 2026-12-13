package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.profileimage.ProfileImages;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 추천 API(02). 역할과 소유자는 행사 snapshot이 판정해서 `@PreAuthorize`를 달지 않는다. */
@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "추천")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RecommendationController {

    // EventController와 같은 규칙이다. 그 상수는 private이라 여기 따로 둔다.
    private static final Pattern LOWERCASE_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final Recommendations recommendations;
    private final ProfileImages profileImages;

    @PostMapping("/api/v1/events/{eventId}/recommendations")
    @UserRequestLimit(RequestBudget.RECOMMENDATION)
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "201")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_EVENT_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "EVENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "EVENT_ALREADY_STARTED, EVENT_CANCELLED, RECOMMENDATION_IN_PROGRESS",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "RECOMMENDATION_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "504",
            description = "RECOMMENDATION_TIMEOUT",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public RecommendationResponse generate(@AuthenticationPrincipal Jwt jwt, @PathVariable String eventId) {
        RecommendationView view = recommendations.generate(eventId(eventId), UUID.fromString(jwt.getSubject()));
        // 응답을 조립한 스냅숏이 끝난 뒤에 한 번 읽는다(ADR profile_image/00 D11)
        return RecommendationResponse.of(
                view,
                recommendations.isPlaybackEnabled(),
                profileImages.ofArtists(view.items().stream()
                        .map(RecommendationView.Item::artistId)
                        .toList()));
    }

    @GetMapping("/api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url")
    @UserRequestLimit(RequestBudget.AUDIO_URL)
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_EVENT_ID, INVALID_RECOMMENDATION_ID, INVALID_MUSIC_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "EVENT_NOT_FOUND, RECOMMENDATION_NOT_FOUND, MUSIC_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "RECOMMENDATION_OUTDATED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "PLAYBACK_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public AudioUrlResponse audioUrl(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String eventId,
            @PathVariable String recommendationId,
            @PathVariable String musicId) {
        recommendations.requirePlayback();
        return AudioUrlResponse.of(recommendations.audioUrl(
                eventId(eventId),
                pathId(recommendationId, ErrorCode.INVALID_RECOMMENDATION_ID),
                pathId(musicId, ErrorCode.INVALID_MUSIC_ID),
                UUID.fromString(jwt.getSubject())));
    }

    /** GET 처리기로 가는 HEAD는 본문 없이 한도·서명·재생 기록만 남기므로 405로 거절한다(02 §2.5). */
    @RequestMapping(
            path = "/api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url",
            method = RequestMethod.HEAD)
    @Operation(hidden = true)
    public void rejectAudioUrlHead() throws HttpRequestMethodNotSupportedException {
        throw new HttpRequestMethodNotSupportedException(RequestMethod.HEAD.name(), List.of(RequestMethod.GET.name()));
    }

    private static UUID eventId(String value) {
        return pathId(value, ErrorCode.INVALID_EVENT_ID);
    }

    static UUID pathId(String value, ErrorCode invalid) {
        if (!LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(invalid);
        }
        return UUID.fromString(value);
    }
}
