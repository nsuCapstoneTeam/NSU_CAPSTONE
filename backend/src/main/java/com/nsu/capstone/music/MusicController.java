package com.nsu.capstone.music;

import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.global.web.MultipartEndpoint;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.MultipartConfigElement;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequiredArgsConstructor
@Tag(name = "곡")
class MusicController {

    private final MusicUploads uploads;

    private final CopyrightRegistrations registrations;

    private final MultipartConfigElement multipartLimits;

    @PostMapping(path = "/api/v1/me/music", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ARTIST')")
    @MultipartEndpoint
    @UserRequestLimit(RequestBudget.MUSIC)
    @ResponseStatus(HttpStatus.CREATED)
    MusicView upload(@AuthenticationPrincipal Jwt caller, MultipartHttpServletRequest request) {
        return uploads.upload(UUID.fromString(caller.getSubject()), new MultipartFormParts(request, multipartLimits));
    }

    @PutMapping(
            path = "/api/v1/me/music/{musicId}/copyright-registration",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ARTIST')")
    @MultipartEndpoint
    @UserRequestLimit(RequestBudget.MUSIC)
    MusicView submitCopyrightRegistration(
            @AuthenticationPrincipal Jwt caller, @PathVariable String musicId, MultipartHttpServletRequest request) {
        return registrations.submit(
                UUID.fromString(caller.getSubject()), musicId, new MultipartFormParts(request, multipartLimits));
    }
}
