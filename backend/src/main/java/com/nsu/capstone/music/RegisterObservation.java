package com.nsu.capstone.music;

import java.time.Duration;
import java.util.Optional;

/** 등록 PUT 한 번에서 본 것. HTTP를 이 타입으로 바꾸는 일은 {@code AiAudioWire}가 한다(ADR music_upload/06 §8). */
sealed interface RegisterObservation {

    record Ready(Optional<Sha256> profile) implements RegisterObservation {}

    /** {@code 409 AUDIO_PROCESSING} */
    record Processing(Optional<Sha256> profile) implements RegisterObservation {}

    /** 읽기 timeout, 또는 보낸 뒤 연결이 끊겨 AI에 닿았는지 모른다. */
    record TimedOut() implements RegisterObservation {}

    /** 요청이 닿지 않았다. */
    record Unreachable() implements RegisterObservation {}

    /** {@code 429}와 {@code 5xx} 가운데 AI가 잠시 못 받는다고 한 답. {@code retryAfter}가 0이면 헤더가 없다. */
    record Busy(Resend resend, Duration retryAfter) implements RegisterObservation {}

    /** {@code 503}이 아닌 {@code 5xx}에 {@code retryable=true}가 없다. */
    record ServerFault(AttemptResult.SetupAlert label) implements RegisterObservation {}

    record InputRejected(AiErrorFacts facts) implements RegisterObservation {}

    /** 이 revision으로는 다시 해도 결과가 같다는 거절 */
    record Refused(AttemptResult.FailCause cause) implements RegisterObservation {}

    record SetupFault(AttemptResult.SetupAlert label) implements RegisterObservation {}

    enum Resend {
        /** {@code 503} + {@code retryable=true}: profile을 알면 상태를 먼저 본다. */
        CHECK_FIRST,
        /** 그 밖의 {@code retryable=true}: 같은 PUT을 다시 보낼 수 있다. */
        SEND_AGAIN,
        /** {@code retryable}이 true가 아닌 {@code 429}·{@code 503} */
        LATER
    }
}
