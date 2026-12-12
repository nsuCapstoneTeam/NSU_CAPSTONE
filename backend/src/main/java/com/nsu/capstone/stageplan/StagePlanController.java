package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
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
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequestMapping("/api/v1/events/{eventId}/stage-plan")
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(
        responseCode = "400",
        description = "INVALID_EVENT_ID",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(
        responseCode = "404",
        description = "EVENT_NOT_FOUND",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "행사 무대 도면")
@RequiredArgsConstructor
class StagePlanController {

    private static final Pattern LOWERCASE_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final StagePlanReader reader;
    private final StagePlanWriter writer;
    private final MultipartConfigElement multipartLimits;

    /** OpenAPI 문서에만 쓰는 본문 모양. 서버는 이 타입으로 읽지 않는다. */
    @Schema(name = "StagePlanForm")
    record Form(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            MultipartFile file) {}

    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @MultipartEndpoint
    @UserRequestLimit(RequestBudget.EVENT_CHANGE)
    @RequestBody(
            required = true,
            content =
                    @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = Form.class)))
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR, UNSUPPORTED_STAGE_PLAN_FORMAT, STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "EVENT_CANCELLED, EVENT_ALREADY_STARTED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "413", description = "ProblemDetail(파일 10MiB 초과)", content = @Content)
    @ApiResponse(
            responseCode = "503",
            description = "STAGE_PLAN_UNAVAILABLE, STAGE_PLAN_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    StagePlanResponse replace(
            @AuthenticationPrincipal Jwt caller, @PathVariable String eventId, MultipartHttpServletRequest request) {
        return writer.replace(
                eventId(eventId), UUID.fromString(caller.getSubject()), new MultipartParts(request, multipartLimits));
    }

    @GetMapping
    @ApiResponse(responseCode = "200")
    StagePlanResponse read(@AuthenticationPrincipal Jwt caller, @PathVariable String eventId) {
        return reader.read(eventId(eventId), UUID.fromString(caller.getSubject()));
    }

    @DeleteMapping
    @UserRequestLimit(RequestBudget.EVENT_CHANGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "STAGE_PLAN_BUSY",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    void remove(@AuthenticationPrincipal Jwt caller, @PathVariable String eventId) {
        writer.remove(eventId(eventId), UUID.fromString(caller.getSubject()));
    }

    /** 경로 값은 문자열로 받아 직접 검사한다. UUID 타입으로 받으면 변환 실패가 Spring 표준 400이 된다. */
    private static UUID eventId(String value) {
        if (!LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.INVALID_EVENT_ID);
        }
        return UUID.fromString(value);
    }
}
