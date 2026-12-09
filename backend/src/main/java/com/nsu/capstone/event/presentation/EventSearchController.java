package com.nsu.capstone.event.presentation;

import com.nsu.capstone.event.application.EventSearchService;
import com.nsu.capstone.event.config.EventSearchProperties;
import com.nsu.capstone.event.presentation.dto.EventSliceResponse;
import com.nsu.capstone.event.presentation.dto.RegionCountsResponse;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 행사 찾기(15 행사 찾기 API). 로그인한 사용자는 모두 부른다. */
@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "행사")
@RequestMapping("/api/v1/events")
@RequiredArgsConstructor
public class EventSearchController {

    private final EventSearchService eventSearchService;
    private final EventSearchProperties properties;

    @GetMapping
    @EventSearchConditionParameters
    @Parameter(name = "cursor", in = ParameterIn.QUERY, schema = @Schema(type = "string"))
    @Parameter(
            name = "size",
            in = ParameterIn.QUERY,
            schema = @Schema(type = "integer", defaultValue = "20", minimum = "1", maximum = "100"))
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "EVENT_SEARCH_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public EventSliceResponse search(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        requireOpen();
        EventSearchParameters query = new EventSearchParameters(parameters);
        return EventSliceResponse.from(eventSearchService.search(
                UUID.fromString(jwt.getSubject()), query.condition(), query.cursor(), query.size()));
    }

    /** 공개 스위치(15 §1)가 꺼져 있으면 파라미터를 읽기 전에 닫는다. 틀린 파라미터도 503이다(15 §7). */
    private void requireOpen() {
        if (!properties.enabled()) {
            throw new BusinessException(ErrorCode.EVENT_SEARCH_UNAVAILABLE);
        }
    }

    /** `cursor`·`size`는 이 API의 파라미터가 아니라 읽지 않는다. */
    @GetMapping("/region-counts")
    @EventSearchConditionParameters
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "EVENT_SEARCH_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public RegionCountsResponse regionCounts(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        requireOpen();
        return RegionCountsResponse.from(eventSearchService.countByRegion(
                UUID.fromString(jwt.getSubject()), new EventSearchParameters(parameters).condition()));
    }
}
