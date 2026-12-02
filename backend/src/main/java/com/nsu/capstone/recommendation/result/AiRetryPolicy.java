package com.nsu.capstone.recommendation.result;

import java.time.Duration;
import java.util.Set;

/** AI 곡 검색의 재시도 분류와 전체 마감 예산(서버 협의 010, 02 §5.4). 시간은 모두 첫 전송부터 잰 경과 시간이다. */
record AiRetryPolicy(Duration connectTimeout, Duration readTimeout, Duration totalTimeout, Duration recheckTimeout) {

    private static final Set<Integer> NEVER_RESENT = Set.of(400, 401, 403, 413, 415, 422);

    sealed interface Failure {
        /** retryable은 오류 본문에 없으면 null, retryAfter는 헤더가 없으면 null이다. */
        record HttpError(int status, Boolean retryable, Duration retryAfter) implements Failure {}

        record ConnectFailed() implements Failure {}

        record ReadTimedOut() implements Failure {}

        record InvalidResponse() implements Failure {}
    }

    sealed interface Decision {
        record Resend(Duration waitBefore) implements Decision {}

        record Unavailable() implements Decision {}

        record TimedOut() implements Decision {}
    }

    Decision afterFailure(Failure failure, int attempt, Duration elapsed) {
        if (failure instanceof Failure.HttpError error && !mayResend(error)) {
            return new Decision.Unavailable();
        }
        return new Decision.Resend(Duration.ZERO);
    }

    /** 429와 503은 보낸다. 그 밖의 상태는 AI가 retryable을 true로 준 때만 보낸다. */
    private static boolean mayResend(Failure.HttpError error) {
        if (NEVER_RESENT.contains(error.status()) || Boolean.FALSE.equals(error.retryable())) {
            return false;
        }
        return error.status() == 429 || error.status() == 503 || Boolean.TRUE.equals(error.retryable());
    }
}
