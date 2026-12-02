package com.nsu.capstone.recommendation.result;

import java.time.Duration;
import java.util.Optional;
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
        if (failure instanceof Failure.ReadTimedOut || elapsed.compareTo(totalTimeout) > 0) {
            return new Decision.TimedOut();
        }
        if (attempt > 1 || !mayResend(failure)) {
            return new Decision.Unavailable();
        }
        Duration wait = requestedWait(failure);
        // 남은 시간에서 빼고 비교한다. Retry-After는 AI가 준 값이라 더하면 넘칠 수 있다.
        Duration spare = totalTimeout.minus(elapsed).minus(recheckTimeout).minus(attemptTimeout());
        if (wait.compareTo(spare) > 0) {
            return new Decision.Unavailable();
        }
        return new Decision.Resend(wait);
    }

    /** 대기 뒤 다시 보내기 전 확인에 줄 시간. 비어 있으면 확인도 재전송도 하지 않는다. */
    Optional<Duration> recheckLimit(Duration elapsed) {
        Duration spare = totalTimeout.minus(elapsed).minus(attemptTimeout());
        if (!spare.isPositive()) {
            return Optional.empty();
        }
        return Optional.of(spare.compareTo(recheckTimeout) < 0 ? spare : recheckTimeout);
    }

    boolean fitsAnotherAttempt(Duration elapsed) {
        return elapsed.plus(attemptTimeout()).compareTo(totalTimeout) <= 0;
    }

    private static Duration requestedWait(Failure failure) {
        return failure instanceof Failure.HttpError error && error.retryAfter() != null
                ? error.retryAfter()
                : Duration.ZERO;
    }

    private Duration attemptTimeout() {
        return connectTimeout.plus(readTimeout);
    }

    private static boolean mayResend(Failure failure) {
        return switch (failure) {
            case Failure.HttpError error -> mayResend(error);
            // 요청이 AI에 닿지 않았으므로 다시 보내도 같은 요청을 두 번 처리하지 않는다.
            case Failure.ConnectFailed _ -> true;
            // 읽기 timeout 뒤에는 AI가 아직 추론 중일 수 있다.
            case Failure.ReadTimedOut _, Failure.InvalidResponse _ -> false;
        };
    }

    /** 429와 503은 보낸다. 그 밖의 상태는 AI가 retryable을 true로 준 때만 보낸다. */
    private static boolean mayResend(Failure.HttpError error) {
        if (NEVER_RESENT.contains(error.status()) || Boolean.FALSE.equals(error.retryable())) {
            return false;
        }
        return error.status() == 429 || error.status() == 503 || Boolean.TRUE.equals(error.retryable());
    }
}
