package com.nsu.capstone.comment.application;

import com.nsu.capstone.global.text.UserText;
import org.jspecify.annotations.Nullable;

/** 검사를 마친 댓글 본문. 컨트롤러는 본문을 문자열 그대로 넘기고, 이 클래스가 규칙을 한 곳에서 검사한다. */
record CommentBody(String value) {

    private static final int MAX_LENGTH = 1000;

    /** 줄바꿈을 LF로 맞춘 뒤 공용 규칙({@link UserText})을 적용한다(10 행사 댓글 API §3). */
    static CommentBody parse(@Nullable String raw) {
        String lines = raw == null ? null : raw.replace("\r\n", "\n").replace('\r', '\n');
        return new CommentBody(UserText.required(lines, MAX_LENGTH));
    }
}
