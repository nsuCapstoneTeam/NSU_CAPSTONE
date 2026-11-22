package com.nsu.capstone.comment.application;

import org.jspecify.annotations.Nullable;

/** 목록 한 쪽의 크기. 요청이 주지 않으면 기본값이다(10 행사 댓글 API §5.3). */
record PageSize(int value) {

    private static final int DEFAULT = 20;

    static PageSize parse(@Nullable String raw) {
        return new PageSize(raw == null ? DEFAULT : Integer.parseInt(raw));
    }
}
