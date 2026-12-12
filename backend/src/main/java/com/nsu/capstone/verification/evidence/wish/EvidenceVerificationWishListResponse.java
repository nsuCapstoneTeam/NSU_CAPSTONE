package com.nsu.capstone.verification.evidence.wish;

import com.nsu.capstone.trust.profile.domain.VerificationType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 목록 응답. 항목은 최대 3개라 페이지가 없다(계약 21 §2). */
public record EvidenceVerificationWishListResponse(List<Item> items) {

    @Schema(name = "EvidenceVerificationWishItem")
    public record Item(
            @Schema(allowableValues = {"BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY"})
            VerificationType verificationType,

            String wishedAt) {}

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");

    static EvidenceVerificationWishListResponse from(List<Wish> wishes) {
        return new EvidenceVerificationWishListResponse(wishes.stream()
                .map(wish -> new Item(
                        wish.verificationType(),
                        TIMESTAMP.format(wish.wishedAt().atZone(ZONE))))
                .toList());
    }
}
