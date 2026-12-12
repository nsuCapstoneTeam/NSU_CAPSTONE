package com.nsu.capstone.offer.presentation.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

/** 섭외 요청 본문(계약 22 §2.2). 값 검사는 서비스가 한다(계정 상태 검사 뒤, 400). */
public record OfferRequest(
        @Schema(requiredMode = REQUIRED, format = "uuid") String artistId,
        @Schema(requiredMode = REQUIRED, types = "integer") BigDecimal fee,
        @Schema(types = {"string", "null"}) String message) {}
