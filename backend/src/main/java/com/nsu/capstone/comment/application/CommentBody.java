package com.nsu.capstone.comment.application;

import com.nsu.capstone.global.text.UserText;
import org.jspecify.annotations.Nullable;

/** 검사를 마친 댓글 본문. 컨트롤러는 본문을 문자열 그대로 넘기고, 이 클래스가 규칙을 한 곳에서 검사한다. */
record CommentBody(String value) {

    private static final int MAX_LENGTH = 1000;

    static CommentBody parse(@Nullable String raw) {
        return new CommentBody(UserText.required(raw, MAX_LENGTH));
    }
}
