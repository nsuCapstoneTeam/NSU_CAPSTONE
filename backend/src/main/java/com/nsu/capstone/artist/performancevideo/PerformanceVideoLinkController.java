package com.nsu.capstone.artist.performancevideo;

import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.identity.application.ArtistReadAccess;
import com.nsu.capstone.identity.domain.UserRole;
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
@RequiredArgsConstructor
public class PerformanceVideoLinkController {

    private final PerformanceVideoLinkService links;

    @GetMapping("/api/v1/artists/{artistId}/performance-video-links")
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
    public PerformanceVideoLinkResponse add(
            @AuthenticationPrincipal Jwt jwt, @RequestBody PerformanceVideoLinkRequest request) {
        return PerformanceVideoLinkResponse.of(links.add(UUID.fromString(jwt.getSubject()), request));
    }

    @DeleteMapping("/api/v1/me/performance-video-links/{performanceVideoLinkId}")
    @PreAuthorize("hasRole('ARTIST')")
    @UserRequestLimit(RequestBudget.PERFORMANCE_VIDEO_LINK)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String performanceVideoLinkId) {
        links.delete(
                UUID.fromString(jwt.getSubject()), PerformanceVideoLinkService.parseLinkId(performanceVideoLinkId));
    }
}
