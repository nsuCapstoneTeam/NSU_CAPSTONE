package com.nsu.capstone.verification.evidence.wish;

import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "증빙 확인 희망 항목")
@PreAuthorize("hasRole('ARTIST')")
@RequestMapping("/api/v1/me/evidence-verification-wishes")
@RequiredArgsConstructor
public class EvidenceVerificationWishController {

    private final EvidenceVerificationWishes wishes;

    @PutMapping("/{verificationType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.EVIDENCE_VERIFICATION_WISH)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_VERIFICATION_TYPE(세 값이 아님)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(ARTIST가 아니거나 계정이 ACTIVE가 아님), DEMO_WRITE_NOT_ALLOWED(시연 서버 허용 목록 밖)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "EVIDENCE_VERIFICATION_WISH_BUSY(잠금을 3초 안에 잡지 못함, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void save(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable
                    @Schema(
                            allowableValues = {"BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY"
                            })
                    String verificationType) {
        wishes.save(UUID.fromString(jwt.getSubject()), EvidenceVerificationWishes.parse(verificationType));
    }

    @DeleteMapping("/{verificationType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.EVIDENCE_VERIFICATION_WISH)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_VERIFICATION_TYPE(세 값이 아님)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(ARTIST가 아니거나 계정이 ACTIVE가 아님), DEMO_WRITE_NOT_ALLOWED(시연 서버 허용 목록 밖)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "EVIDENCE_VERIFICATION_WISH_BUSY(잠금을 3초 안에 잡지 못함, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void delete(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable
                    @Schema(
                            allowableValues = {"BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY"
                            })
                    String verificationType) {
        wishes.delete(UUID.fromString(jwt.getSubject()), EvidenceVerificationWishes.parse(verificationType));
    }

    @GetMapping
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(ARTIST가 아님)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public EvidenceVerificationWishListResponse list(@AuthenticationPrincipal Jwt jwt) {
        return EvidenceVerificationWishListResponse.from(wishes.list(UUID.fromString(jwt.getSubject())));
    }
}
