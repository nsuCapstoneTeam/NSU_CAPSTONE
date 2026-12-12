package com.nsu.capstone.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;

/** 지원·섭외 요청의 오류 코드(API 22 §8). 코드 문자열, 상태, 메시지가 계약과 같다. */
class OfferErrorCodeTest {

    static Stream<Arguments> codes() {
        return Stream.of(
                Arguments.of("INVALID_OFFER_ID", HttpStatus.BAD_REQUEST, "섭외 건 식별자 형식이 올바르지 않습니다."),
                Arguments.of("OFFER_NOT_FOUND", HttpStatus.NOT_FOUND, "섭외 건을 찾을 수 없습니다."),
                Arguments.of("OFFER_ALREADY_EXISTS", HttpStatus.CONFLICT, "이 행사와 아티스트 사이에 진행 중인 지원이나 섭외 요청이 있습니다."),
                Arguments.of("OFFER_REJECTED", HttpStatus.CONFLICT, "상대가 거절한 요청은 다시 보낼 수 없습니다."),
                Arguments.of("OFFER_ALREADY_CLOSED", HttpStatus.CONFLICT, "이미 취소되었거나 거절된 요청입니다."),
                Arguments.of("EVENT_HAS_OFFERS", HttpStatus.CONFLICT, "지원이나 섭외 요청 기록이 있는 행사는 삭제할 수 없습니다."),
                Arguments.of("OFFER_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."));
    }

    @ParameterizedTest
    @MethodSource("codes")
    void 코드_상태_메시지가_계약과_같다(String name, HttpStatus status, String message) {
        ErrorCode code = ErrorCode.valueOf(name);

        assertThat(code.getCode()).isEqualTo(name);
        assertThat(code.getHttpStatus()).isEqualTo(status);
        assertThat(code.getMessage()).isEqualTo(message);
    }
}
