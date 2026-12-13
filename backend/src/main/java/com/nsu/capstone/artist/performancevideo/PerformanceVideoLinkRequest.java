package com.nsu.capstone.artist.performancevideo;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.text.UserText;
import com.nsu.capstone.global.web.JsonStringOnlyDeserializer;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 추가 요청 본문(17 §2). 숫자·불리언·객체를 문자열로 바꾸지 않고 Spring 표준 400으로 거절한다. */
record PerformanceVideoLinkRequest(
        @JsonDeserialize(using = JsonStringOnlyDeserializer.class) @Schema(requiredMode = REQUIRED)
        String url,

        @JsonDeserialize(using = JsonStringOnlyDeserializer.class) @Schema(requiredMode = REQUIRED)
        String title) {

    private static final int TITLE_MAX = 60;

    /** 빠진 값과 제목 규칙 위반이 주소 오류보다 먼저다(17 §4.2). */
    PerformanceVideoLinkDraft toDraft() {
        if (url == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        String trimmedTitle = UserText.required(title, TITLE_MAX);
        ParsedVideo video = VideoUrlParser.parse(url)
                .orElseThrow(() -> new BusinessException(ErrorCode.PERFORMANCE_VIDEO_LINK_URL_INVALID));
        return new PerformanceVideoLinkDraft(video, trimmedTitle);
    }
}
