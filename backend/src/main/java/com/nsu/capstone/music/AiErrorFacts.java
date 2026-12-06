package com.nsu.capstone.music;

/** AI 오류 응답에서 패턴을 통과한 값. 통과하지 못했거나 없는 글자 값은 {@code UNKNOWN}, HTTP 응답이 없으면 상태는 0이다. */
record AiErrorFacts(int status, String code, String reason, String requestId) {

    static final String UNKNOWN = "UNKNOWN";
}
