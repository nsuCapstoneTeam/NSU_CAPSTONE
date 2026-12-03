package com.nsu.capstone.recommendation.result;

/** AI의 2xx 응답이 02 §1.2 검사를 통과하지 못했다. 메시지에는 AI가 보낸 값을 담지 않는다. */
class InvalidAiResponseException extends RuntimeException {

    InvalidAiResponseException(String message) {
        super(message);
    }
}
