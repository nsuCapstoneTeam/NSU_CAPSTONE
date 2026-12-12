package com.nsu.capstone.global.exception;

import java.sql.SQLTransientConnectionException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * DB 연결 대기 실패를 `503 SERVER_BUSY`와 `Retry-After`로 답한다(ADR db_timeouts/03). `GlobalExceptionHandler`의 모든 처리기보다 먼저 골라지도록 가장
 * 앞 순서다.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ConnectionWaitFailureHandler {

    /** 인자 타입이 Exception이면 Spring은 바깥 예외를 넘긴다. 그래서 로그의 클래스 이름 사슬이 바깥부터 나온다. */
    @ExceptionHandler(SQLTransientConnectionException.class)
    ResponseEntity<ErrorResponse> handle(Exception exception) {
        ConnectionWaitFailure.log(exception);
        // Content-Type을 명시해 Accept가 JSON을 받지 않는 요청(text/html)에도 JSON으로 답한다
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ConnectionWaitFailure.RETRY_AFTER_SECONDS))
                .contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.from(ErrorCode.SERVER_BUSY));
    }
}
