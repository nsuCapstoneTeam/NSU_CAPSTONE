package com.nsu.capstone.admin.artist.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;

/** 이력 조회의 페이지 범위(00 §5). */
public record HistoryWindow(int page, int size) {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    /** 요청의 문자열 `page`·`size`를 읽는다. 없으면 0과 20이고, 범위를 벗어나면 VALIDATION_ERROR다. */
    public static HistoryWindow of(String page, String size) {
        return new HistoryWindow(integer(page, 0, 0, Integer.MAX_VALUE), integer(size, DEFAULT_SIZE, 1, MAX_SIZE));
    }

    /** 건너뛸 행 수. 큰 `page`가 int를 넘지 않게 long이다. */
    public long offset() {
        return (long) page * size;
    }

    private static int integer(String value, int defaultValue, int min, int max) {
        if (value == null) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < min || parsed > max) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            return parsed;
        } catch (NumberFormatException notNumber) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
