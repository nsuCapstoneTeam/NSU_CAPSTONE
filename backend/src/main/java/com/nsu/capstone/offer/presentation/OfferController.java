package com.nsu.capstone.offer.presentation;

import com.nsu.capstone.event.presentation.dto.PageResponse;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.offer.application.OfferQueryService;
import com.nsu.capstone.offer.application.OfferWrites;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.presentation.dto.ApplicationRequest;
import com.nsu.capstone.offer.presentation.dto.EventOfferResponse;
import com.nsu.capstone.offer.presentation.dto.MyOfferResponse;
import com.nsu.capstone.offer.presentation.dto.OfferRequest;
import com.nsu.capstone.offer.presentation.dto.OfferResponse;
import com.nsu.capstone.offer.repository.OfferRow;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "섭외")
@RequiredArgsConstructor
public class OfferController {

    private static final Pattern LOWERCASE_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final OfferWrites offerWrites;
    private final OfferQueryService offerQueryService;

    @PostMapping("/api/v1/events/{eventId}/applications")
    @ResponseStatus(HttpStatus.CREATED)
    @UserRequestLimit(RequestBudget.OFFER)
    @ApiResponse(responseCode = "201")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_EVENT_ID, VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description =
                    "ACCESS_DENIED(역할·계정 상태), DEMO_WRITE_NOT_ALLOWED, IDENTITY_VERIFICATION_REQUIRED, PROFILE_REQUIRED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "EVENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "EVENT_CANCELLED, EVENT_ALREADY_STARTED, OFFER_ALREADY_EXISTS, OFFER_REJECTED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "OFFER_BUSY(잠금 3초 대기 초과나 동시 변경과의 겹침, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public OfferResponse apply(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String eventId, @RequestBody ApplicationRequest request) {
        OfferRow offer = offerWrites.apply(
                UUID.fromString(jwt.getSubject()), eventId(eventId), request.fee(), request.message());
        return OfferResponse.of(offer, offer.eventRevision());
    }

    @PostMapping("/api/v1/events/{eventId}/offers")
    @ResponseStatus(HttpStatus.CREATED)
    @UserRequestLimit(RequestBudget.OFFER)
    @ApiResponse(responseCode = "201")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_EVENT_ID, VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(역할·계정 상태·다른 등록자의 PUBLIC 행사), DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "EVENT_NOT_FOUND, ARTIST_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "EVENT_CANCELLED, EVENT_ALREADY_STARTED, OFFER_ALREADY_EXISTS, OFFER_REJECTED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "OFFER_BUSY(잠금 3초 대기 초과나 동시 변경과의 겹침, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public OfferResponse offer(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String eventId, @RequestBody OfferRequest request) {
        OfferRow offer = offerWrites.offer(
                UUID.fromString(jwt.getSubject()),
                eventId(eventId),
                request.artistId(),
                request.fee(),
                request.message());
        return OfferResponse.of(offer, offer.eventRevision());
    }

    @GetMapping("/api/v1/events/{eventId}/offers")
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_EVENT_ID, VALIDATION_ERROR(initiator·page·size가 틀림)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(EVENT_PARTNER가 아니거나 다른 등록자의 PUBLIC 행사)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "EVENT_NOT_FOUND(없음, 삭제됨, 다른 등록자의 PRIVATE 행사)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public PageResponse<EventOfferResponse> eventOffers(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String eventId,
            @Parameter(schema = @Schema(implementation = OfferInitiator.class)) @RequestParam(required = false)
                    String initiator,
            @Parameter(schema = @Schema(types = "integer", minimum = "0", defaultValue = "0"))
                    @RequestParam(required = false)
                    String page,
            @Parameter(schema = @Schema(types = "integer", minimum = "1", maximum = "100", defaultValue = "20"))
                    @RequestParam(required = false)
                    String size) {
        UUID event = eventId(eventId);
        return PageResponse.from(
                offerQueryService.eventOffers(
                        UUID.fromString(jwt.getSubject()),
                        event,
                        OfferListParams.initiator(initiator),
                        OfferListParams.page(page),
                        OfferListParams.size(size)),
                EventOfferResponse::from);
    }

    @GetMapping("/api/v1/me/offers")
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR(initiator·eventId·page·size가 틀림)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(ARTIST가 아님)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public PageResponse<MyOfferResponse> myOffers(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(schema = @Schema(implementation = OfferInitiator.class)) @RequestParam(required = false)
                    String initiator,
            @Parameter(schema = @Schema(types = "string", format = "uuid")) @RequestParam(required = false)
                    String eventId,
            @Parameter(schema = @Schema(types = "integer", minimum = "0", defaultValue = "0"))
                    @RequestParam(required = false)
                    String page,
            @Parameter(schema = @Schema(types = "integer", minimum = "1", maximum = "100", defaultValue = "20"))
                    @RequestParam(required = false)
                    String size) {
        return PageResponse.from(
                offerQueryService.myOffers(
                        UUID.fromString(jwt.getSubject()),
                        OfferListParams.initiator(initiator),
                        OfferListParams.eventId(eventId),
                        OfferListParams.page(page),
                        OfferListParams.size(size)),
                MyOfferResponse::from);
    }

    @PutMapping("/api/v1/offers/{offerId}/cancellation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.OFFER)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_OFFER_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(당사자의 반대쪽 연산·계정 상태), DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "OFFER_NOT_FOUND(없음, 당사자가 아님, 숨음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "OFFER_ALREADY_CLOSED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "OFFER_BUSY(잠금 3초 대기 초과나 동시 변경과의 겹침, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable String offerId) {
        offerWrites.cancel(UUID.fromString(jwt.getSubject()), offerId(offerId));
    }

    @PutMapping("/api/v1/offers/{offerId}/rejection")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.OFFER)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_OFFER_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(당사자의 반대쪽 연산·계정 상태), DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "OFFER_NOT_FOUND(없음, 당사자가 아님, 숨음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "OFFER_ALREADY_CLOSED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "OFFER_BUSY(잠금 3초 대기 초과나 동시 변경과의 겹침, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void reject(@AuthenticationPrincipal Jwt jwt, @PathVariable String offerId) {
        offerWrites.reject(UUID.fromString(jwt.getSubject()), offerId(offerId));
    }

    private static UUID eventId(String value) {
        if (!LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.INVALID_EVENT_ID);
        }
        return UUID.fromString(value);
    }

    /** 경로 값은 문자열로 받아 직접 검사한다. UUID 타입으로 받으면 변환 실패가 Spring 표준 400이 된다(00 §8). */
    private static UUID offerId(String value) {
        if (!LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.INVALID_OFFER_ID);
        }
        return UUID.fromString(value);
    }
}
