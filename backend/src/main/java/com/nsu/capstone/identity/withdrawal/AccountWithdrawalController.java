package com.nsu.capstone.identity.withdrawal;

import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(
        responseCode = "403",
        description = "ACCESS_DENIED(ACTIVE가 아닌 계정)",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "회원 탈퇴")
@RequestMapping("/api/v1/me/withdrawal")
@RequiredArgsConstructor
class AccountWithdrawalController {

    private final AccountWithdrawalService withdrawal;

    @PostMapping("/phone-verification/send")
    @UserRequestLimit(RequestBudget.WITHDRAWAL)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "409",
            description = "WITHDRAWAL_METHOD_MISMATCH(비밀번호로 가입한 계정)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "429",
            description = "TOO_MANY_REQUESTS, VERIFICATION_REQUEST_LIMIT_EXCEEDED, VERIFICATION_ATTEMPT_LIMIT_EXCEEDED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "VERIFICATION_DELIVERY_FAILED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    void sendVerificationCode(@AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        withdrawal.sendVerificationCode(UUID.fromString(jwt.getSubject()), request.getRemoteAddr());
    }

    @PostMapping
    @UserRequestLimit(RequestBudget.WITHDRAWAL)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR, WITHDRAWAL_PASSWORD_INVALID, VERIFICATION_CODE_INVALID, "
                    + "VERIFICATION_CODE_EXPIRED. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "WITHDRAWAL_METHOD_MISMATCH",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "429",
            description = "TOO_MANY_REQUESTS, VERIFICATION_ATTEMPT_LIMIT_EXCEEDED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "WITHDRAWAL_BUSY, RATE_LIMIT_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    void withdraw(@AuthenticationPrincipal Jwt jwt, @RequestBody WithdrawalRequest body, HttpServletRequest request) {
        withdrawal.withdraw(
                UUID.fromString(jwt.getSubject()), body.password(), body.verificationCode(), request.getRemoteAddr());
    }
}
