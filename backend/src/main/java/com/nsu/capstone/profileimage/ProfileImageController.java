package com.nsu.capstone.profileimage;

import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.global.web.MultipartEndpoint;
import com.nsu.capstone.global.web.MultipartParts;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequestMapping("/api/v1/me/profile-image")
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(
        responseCode = "403",
        description = "ACCESS_DENIED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "프로필 이미지")
@RequiredArgsConstructor
class ProfileImageController {

    private final ProfileImageWriter writer;
    private final MultipartConfigElement multipartLimits;

    /** OpenAPI 문서에만 쓰는 본문 모양. 서버는 이 타입으로 읽지 않는다. */
    @Schema(name = "ProfileImageForm")
    record Form(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) MultipartFile image) {}

    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ARTIST', 'EVENT_PARTNER')")
    @MultipartEndpoint
    @UserRequestLimit(RequestBudget.PROFILE)
    @RequestBody(
            required = true,
            content =
                    @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = Form.class)))
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description =
                    "VALIDATION_ERROR, UNSUPPORTED_PROFILE_IMAGE_FORMAT, PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "413", description = "ProblemDetail(파일 10MiB 초과)", content = @Content)
    @ApiResponse(
            responseCode = "503",
            description = "PROFILE_IMAGE_UNAVAILABLE, PROFILE_IMAGE_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    ProfileImageResponse replace(@AuthenticationPrincipal Jwt caller, MultipartHttpServletRequest request) {
        writer.replace(UUID.fromString(caller.getSubject()), new MultipartParts(request, multipartLimits));
        return new ProfileImageResponse(null);
    }

    @DeleteMapping
    @PreAuthorize("hasAnyRole('ARTIST', 'EVENT_PARTNER')")
    @UserRequestLimit(RequestBudget.PROFILE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "503",
            description = "PROFILE_IMAGE_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    void remove(@AuthenticationPrincipal Jwt caller) {
        writer.remove(UUID.fromString(caller.getSubject()));
    }
}
