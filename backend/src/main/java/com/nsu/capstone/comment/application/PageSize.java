package com.nsu.capstone.comment.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import org.jspecify.annotations.Nullable;

/** 목록 한 쪽의 크기. 요청이 주지 않으면 기본값이고, 정수가 아니거나 1~100 밖이면 거절한다(10 행사 댓글 API §5.3). */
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
