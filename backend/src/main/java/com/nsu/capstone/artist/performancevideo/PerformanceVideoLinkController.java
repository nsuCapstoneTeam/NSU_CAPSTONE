package com.nsu.capstone.artist.performancevideo;

import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.identity.application.ArtistReadAccess;
import com.nsu.capstone.identity.domain.UserRole;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "공연 영상 링크")
@RequiredArgsConstructor
public class PerformanceVideoLinkController {

    private final PerformanceVideoLinkService links;

    @GetMapping("/api/v1/artists/{artistId}/performance-video-links")
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_ARTIST_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "ARTIST_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public PerformanceVideoLinkListResponse list(@AuthenticationPrincipal Jwt jwt, @PathVariable String artistId) {
        return PerformanceVideoLinkListResponse.of(links.list(
                UUID.fromString(jwt.getSubject()),
                UserRole.valueOf(jwt.getClaimAsString("role")),
                ArtistReadAccess.parseArtistId(artistId)));
    }

    @PostMapping("/api/v1/me/performance-video-links")
    @PreAuthorize("hasRole('ARTIST')")
    @UserRequestLimit(RequestBudget.PERFORMANCE_VIDEO_LINK)
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "201")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR, PERFORMANCE_VIDEO_LINK_URL_INVALID. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS, PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "PERFORMANCE_VIDEO_LINK_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public PerformanceVideoLinkResponse add(
            @AuthenticationPrincipal Jwt jwt, @RequestBody PerformanceVideoLinkRequest request) {
        return PerformanceVideoLinkResponse.of(links.add(UUID.fromString(jwt.getSubject()), request));
    }

    @DeleteMapping("/api/v1/me/performance-video-links/{performanceVideoLinkId}")
    @PreAuthorize("hasRole('ARTIST')")
    @UserRequestLimit(RequestBudget.PERFORMANCE_VIDEO_LINK)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_PERFORMANCE_VIDEO_LINK_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "PERFORMANCE_VIDEO_LINK_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String performanceVideoLinkId) {
        links.delete(
                UUID.fromString(jwt.getSubject()), PerformanceVideoLinkService.parseLinkId(performanceVideoLinkId));
    }
}
