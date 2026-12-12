package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    @GetMapping
    @ApiResponse(responseCode = "200")
    StagePlanResponse read(@AuthenticationPrincipal Jwt caller, @PathVariable String eventId) {
        return reader.read(eventId(eventId), UUID.fromString(caller.getSubject()));
    }

    /** 경로 값은 문자열로 받아 직접 검사한다. UUID 타입으로 받으면 변환 실패가 Spring 표준 400이 된다. */
    private static UUID eventId(String value) {
        if (!LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.INVALID_EVENT_ID);
        }
        return UUID.fromString(value);
    }
}
