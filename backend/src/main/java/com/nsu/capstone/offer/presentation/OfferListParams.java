package com.nsu.capstone.offer.presentation;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.offer.domain.OfferInitiator;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 목록 쿼리 파라미터. 문자열로 받아 직접 검사한다. 타입 변환 실패가 Spring 표준 400이 되지 않게 하기 위해서다(계약 22 §3).
 * 모두 틀리면 VALIDATION_ERROR다.
 */
final class OfferListParams {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    private static final Pattern CANONICAL_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private OfferListParams() {}

    /** 파라미터가 없으면 null(둘 다)이다. 빈 값과 소문자는 틀린 값이다. */
    static OfferInitiator initiator(String value) {
        if (value == null) {
            return null;
        }
        try {
            return OfferInitiator.valueOf(value);
        } catch (IllegalArgumentException notInitiator) {
            throw invalid();
        }
    }

    static UUID eventId(String value) {
        if (value == null) {
            return null;
        }
        if (!CANONICAL_UUID.matcher(value).matches()) {
            throw invalid();
        }
        return UUID.fromString(value);
    }

    static int page(String value) {
        return integer(value, 0, 0, Integer.MAX_VALUE);
    }

    static int size(String value) {
        return integer(value, DEFAULT_SIZE, 1, MAX_SIZE);
    }

    private static int integer(String value, int defaultValue, int min, int max) {
        if (value == null) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < min || parsed > max) {
                throw invalid();
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
}
