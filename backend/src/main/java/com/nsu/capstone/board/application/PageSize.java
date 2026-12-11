package com.nsu.capstone.board.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import org.jspecify.annotations.Nullable;

/** 목록 한 쪽의 크기. 요청이 주지 않으면 기본값이고, 정수가 아니거나 1~100 밖이면 거절한다(14 게시판 API §13.1). */
// shortcut: comment.application.PageSize와 같은 규칙의 사본이다(ADR board_posts/01 결정 10), 세 번째 목록이 생기면 공용으로 올린다
record PageSize(int value) {

    private static final int DEFAULT = 20;
    private static final int MIN = 1;
    private static final int MAX = 100;

    static PageSize parse(@Nullable String raw) {
        if (raw == null) {
            return new PageSize(DEFAULT);
        }
        int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (value < MIN || value > MAX) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return new PageSize(value);
    }
}
