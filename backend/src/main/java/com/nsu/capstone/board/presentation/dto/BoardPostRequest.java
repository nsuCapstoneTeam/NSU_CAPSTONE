package com.nsu.capstone.board.presentation.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.nsu.capstone.board.application.BoardCategory;
import com.nsu.capstone.global.web.JsonStringOnlyDeserializer;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 게시글 작성의 요청 본문(14 게시판 API §3). 세 필드는 JSON 문자열만 받는다. 규칙은 모듈이 쓰기 자격을 확인한 뒤에
 * 검사한다(검사 순서 §7.1). 그래서 필드가 없거나 null이어도 변환 단계에서 거절하지 않는다. 문서의 필수 여부는 @Schema로
 * 보정한다(00 §10.1).
 */
public record BoardPostRequest(
        @Schema(implementation = BoardCategory.class, requiredMode = REQUIRED)
        @JsonDeserialize(using = JsonStringOnlyDeserializer.class)
        String category,

        @Schema(requiredMode = REQUIRED, maxLength = 100) @JsonDeserialize(using = JsonStringOnlyDeserializer.class)
        String title,

        @Schema(requiredMode = REQUIRED, maxLength = 3000) @JsonDeserialize(using = JsonStringOnlyDeserializer.class)
        String body) {}
