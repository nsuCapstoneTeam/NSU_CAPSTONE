package com.nsu.capstone.comment.presentation.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 댓글 쓰기·답글·수정의 요청 본문(10 행사 댓글 API §3). 본문 규칙은 모듈이 자격 확인 뒤에 검사한다(검사 순서 §7.1).
 * 그래서 {@code body}가 없거나 null이어도 변환 단계에서 거절하지 않는다. 문서의 필수 여부는 @Schema로 보정한다(00 §10.1).
 */
public record CommentBodyRequest(
        @Schema(requiredMode = REQUIRED) String body) {}
