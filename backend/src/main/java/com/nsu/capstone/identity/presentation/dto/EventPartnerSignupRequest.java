package com.nsu.capstone.identity.presentation.dto;

import com.nsu.capstone.global.validation.MaxUtf8Bytes;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EventPartnerSignupRequest(
        @NotBlank String signupSessionId,
        @NotBlank @Size(min = 8) @MaxUtf8Bytes(72) String password) {}
