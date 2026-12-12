package com.nsu.capstone.offer.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.text.UserText;
import java.math.BigDecimal;

/** 보내는 쪽이 적은 출연료와 메시지(계약 22 §2.3). 정리한 값이다. */
public record OfferContent(long fee, String message) {

    private static final BigDecimal MAX_FEE = BigDecimal.valueOf(1_000_000_000L);
    private static final int MAX_MESSAGE_LENGTH = 1000;

    /** 출연료가 빠졌거나 정수가 아니거나 범위 밖이면, 메시지가 규칙을 어기면 VALIDATION_ERROR다. */
    public static OfferContent of(BigDecimal fee, String message) {
        return new OfferContent(feeValue(fee), UserText.optionalMultiline(message, MAX_MESSAGE_LENGTH));
    }

    private static long feeValue(BigDecimal fee) {
        if (fee == null || fee.signum() < 0 || fee.compareTo(MAX_FEE) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        try {
            return fee.longValueExact();
        } catch (ArithmeticException notInteger) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
