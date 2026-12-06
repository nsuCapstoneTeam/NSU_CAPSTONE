package com.nsu.capstone.artist.airecommendation;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 켜기 본문(API 13 §2). 필드 규칙은 계정 상태 다음에 검사해야 하므로 {@link #toTurnOn}이 본다.
 *
 * @param consentVersion 화면에 보여 준 AI 분석 동의 문구의 버전
 * @param revision 화면이 마지막으로 받은 상태의 revision
 */
record AiRecommendationRequest(
        @Schema(requiredMode = REQUIRED, maxLength = AiRecommendationRequest.MAX_VERSION_LENGTH)
        String consentVersion,

        @JsonDeserialize(using = AiRecommendationRevisionDeserializer.class)
        @Schema(requiredMode = REQUIRED, minimum = "0")
        Long revision) {

    static final int MAX_VERSION_LENGTH = 64;

    /** 규칙을 지킨 켜기 요청. 버전은 요청 값 그대로 저장한다. */
    record TurnOn(String consentVersion, long seenRevision) {}

    TurnOn toTurnOn() {
        if (consentVersion == null
                || consentVersion.isBlank()
                || consentVersion.length() > MAX_VERSION_LENGTH
                || revision == null
                || revision < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return new TurnOn(consentVersion, revision);
    }
}
