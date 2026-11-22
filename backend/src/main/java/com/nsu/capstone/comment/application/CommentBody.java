package com.nsu.capstone.comment.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import org.jspecify.annotations.Nullable;

/** 검사를 마친 댓글 본문. 컨트롤러는 본문을 문자열 그대로 넘기고, 이 클래스가 규칙을 한 곳에서 검사한다. */
record CommentBody(String value) {

    // shortcut: #254 머지 전 임시 규칙(null만 거절), UserText.required로 교체
    static CommentBody parse(@Nullable String raw) {
        if (raw == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return new CommentBody(raw);
    }
}
