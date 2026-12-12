package com.nsu.capstone.verification.evidence.wish;

import com.nsu.capstone.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.http.HttpStatus;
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
    @ApiResponse(responseCode = "204")
    public void save(@AuthenticationPrincipal Jwt jwt, @PathVariable String verificationType) {
        wishes.save(UUID.fromString(jwt.getSubject()), EvidenceVerificationWishes.parse(verificationType));
    }

    @DeleteMapping("/{verificationType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String verificationType) {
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
