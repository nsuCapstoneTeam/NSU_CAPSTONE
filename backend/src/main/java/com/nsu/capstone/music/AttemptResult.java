package com.nsu.capstone.music;

import java.time.Duration;
import java.util.Optional;

/** 한 시도의 결과(ADR music_upload/06 §3·§9) */
sealed interface AttemptResult {

    /** ready를 확정한 응답의 profile. 그 응답에 없으면 빈 값이다. */
    record Activate(Optional<Sha256> profile) implements AttemptResult {}

    record RejectInput(AiErrorFacts facts) implements AttemptResult {}

    record Fail(FailCause cause) implements AttemptResult {}

    /** {@code PROCESSING}으로 두고 다음에 다시 한다. {@code retryAfter}가 0이면 AI가 시각을 말하지 않은 것이다. */
    record Defer(DeferKind kind, Duration retryAfter, Optional<SetupAlert> alert) implements AttemptResult {}

    enum DeferKind {
        /** 연이은 실패 수를 올리고 backoff 뒤 */
        BACKOFF,
        /** 실패로 세지 않고 바로 다시 대상 */
        NOT_COUNTED
    }

    enum FailCause {
        SOURCE_CONFLICT,
        AI_DELETED,
        FAILED_FINAL,
        SOURCE_INTEGRITY
    }

    /** 설정 오류 알림의 라벨(ADR §14) */
    enum SetupAlert {
        BAD_REQUEST,
        AUTH,
        TOO_LARGE,
        UNSUPPORTED_MEDIA,
        SHA_MISMATCH,
        CONTRACT,
        UNKNOWN_RESPONSE,
        AI_INTERNAL,
        SOURCE_READ,
        NOTIFY_REJECTED
    }
}
