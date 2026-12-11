package com.nsu.capstone.identity.presentation.dto;

import com.nsu.capstone.global.validation.MaxUtf8Bytes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EventPartnerSignupRequest(
        @NotBlank String signupSessionId,

        @Schema(description = "8자 이상, UTF-8 72바이트 이하(완성형 한글만 쓰면 24자)") @NotBlank @Size(min = 8) @MaxUtf8Bytes(72)
        String password) {}
