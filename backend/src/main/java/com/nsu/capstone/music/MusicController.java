package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.global.web.MultipartEndpoint;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.MultipartConfigElement;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequiredArgsConstructor
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "곡")
class MusicController {

    private final MusicUploads uploads;

    private final CopyrightRegistrations registrations;

    private final MusicDeletions deletions;

    private final MultipartConfigElement multipartLimits;

    @GetMapping("/api/v1/me/music")
    @PreAuthorize("hasRole('ARTIST')")
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    MusicListView list(@AuthenticationPrincipal Jwt caller) {
        return uploads.list(UUID.fromString(caller.getSubject()));
    }

    @PostMapping(path = "/api/v1/me/music", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ARTIST')")
    @MultipartEndpoint
    @UserRequestLimit(RequestBudget.MUSIC)
    @ResponseStatus(HttpStatus.CREATED)
    @RequestBody(
            required = true,
            content =
                    @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = MusicFormDocs.Upload.class)))
    @ApiResponse(responseCode = "201")
    @ApiResponse(
            responseCode = "400",
            description =
                    "VALIDATION_ERROR, UNSUPPORTED_AUDIO_FORMAT, REQUIRED_TERMS_NOT_AGREED, RIGHTS_LICENSE_REQUIRED, COVER_MUSIC_NOT_ACCEPTED, THIRD_PARTY_COMPOSITION_NOT_ACCEPTED, COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED, UNSUPPORTED_LICENSE_FORMAT, AUDIO_DURATION_OUT_OF_RANGE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, IDENTITY_VERIFICATION_REQUIRED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "MUSIC_ALREADY_UPLOADED, MUSIC_LIMIT_EXCEEDED, MUSIC_RIGHTS_SUSPENDED, MUSIC_AUDIO_REJECTED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "413",
            description = "LICENSE_TOO_LARGE, ProblemDetail(파일 10MiB 또는 요청 36MiB 초과)",
            content = {
                @Content(
                        mediaType = MediaType.APPLICATION_JSON_VALUE,
                        schema = @Schema(implementation = ErrorResponse.class)),
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class))
            })
    @ApiResponse(
            responseCode = "503",
            description = "MUSIC_UPLOAD_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    MusicView upload(@AuthenticationPrincipal Jwt caller, MultipartHttpServletRequest request) {
        return uploads.upload(UUID.fromString(caller.getSubject()), new MultipartFormParts(request, multipartLimits));
    }

    @PutMapping(
            path = "/api/v1/me/music/{musicId}/copyright-registration",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ARTIST')")
    @MultipartEndpoint
    @UserRequestLimit(RequestBudget.MUSIC)
    @RequestBody(
            required = true,
            content =
                    @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = MusicFormDocs.CopyrightRegistration.class)))
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description =
                    "INVALID_MUSIC_ID, VALIDATION_ERROR, UNSUPPORTED_CERTIFICATE_FORMAT, COPYRIGHT_REGISTRATION_MISMATCH",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, IDENTITY_VERIFICATION_REQUIRED, IDENTITY_NAME_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "MUSIC_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "MUSIC_RIGHTS_SUSPENDED, COPYRIGHT_REGISTRATION_ALREADY_USED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "413",
            description = "CERTIFICATE_TOO_LARGE, ProblemDetail(파일 10MiB 또는 요청 36MiB 초과)",
            content = {
                @Content(
                        mediaType = MediaType.APPLICATION_JSON_VALUE,
                        schema = @Schema(implementation = ErrorResponse.class)),
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class))
            })
    @ApiResponse(
            responseCode = "503",
            description = "COPYRIGHT_REGISTRY_UNAVAILABLE, COPYRIGHT_REGISTRATION_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    MusicView submitCopyrightRegistration(
            @AuthenticationPrincipal Jwt caller, @PathVariable String musicId, MultipartHttpServletRequest request) {
        return registrations.submit(
                UUID.fromString(caller.getSubject()), musicId, new MultipartFormParts(request, multipartLimits));
    }

    @DeleteMapping("/api/v1/me/music/{musicId}")
    @PreAuthorize("hasRole('ARTIST')")
    @UserRequestLimit(RequestBudget.MUSIC)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_MUSIC_ID",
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
            description = "MUSIC_RIGHTS_SUSPENDED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "MUSIC_DELETE_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    void delete(@AuthenticationPrincipal Jwt caller, @PathVariable String musicId) {
        deletions.delete(UUID.fromString(caller.getSubject()), musicId);
    }
}
