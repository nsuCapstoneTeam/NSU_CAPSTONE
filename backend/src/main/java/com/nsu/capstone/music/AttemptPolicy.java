package com.nsu.capstone.music;

import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;

/** 한 시도(점유 한 번)의 다음 행동을 정하는 상태 기계. I/O가 없다(ADR music_upload/06 §7·§8). */
@RequiredArgsConstructor
class AttemptPolicy {

    /** 첫 PUT과 재전송 하나(서버 협의 010) */
    private static final int MAX_PUTS = 2;

    /** 이보다 긴 {@code Retry-After}는 시도 안에서 기다리지 않는다(§8) */
    private static final Duration MAX_RETRY_AFTER_IN_ATTEMPT = Duration.ofSeconds(30);

    private final Duration resendWait;

    private final Duration pollInterval;

    private final int pollMax;

    Step start(Optional<Sha256> profile, Optional<AiVerdict> recorded) {
        State state = new State(0, false, false, 0, profile);
        if (recorded.isPresent()) {
            return finish(state, resultOf(recorded.get()));
        }
        return profile.isPresent() ? getStatus(state, Purpose.INITIAL, Duration.ZERO) : put(state, Duration.ZERO);
    }

    /** {@code sourceSha}는 이 revision의 원본 SHA-256이다. */
    Step onStatus(State state, Sha256 sourceSha, StatusObservation observation) {
        return switch (observation) {
            case StatusObservation.Processing _ ->
                state.pollsSent() < pollMax ? getStatus(state, Purpose.POLL, pollInterval) : putAfterStatus(state);
            case StatusObservation.NotRegistered _ -> putAfterStatus(state);
            case StatusObservation.Ready ready ->
                confirmed(state, ready.sourceSha(), sourceSha, new AttemptResult.Activate(state.profile()));
            case StatusObservation.InputRejected rejected ->
                confirmed(state, rejected.sourceSha(), sourceSha, new AttemptResult.RejectInput(rejected.facts()));
            case StatusObservation.FailedFinal failed ->
                confirmed(
                        state,
                        failed.sourceSha(),
                        sourceSha,
                        new AttemptResult.Fail(AttemptResult.FailCause.FAILED_FINAL));
            case StatusObservation.FailedRetryable _ -> putAfterStatus(state);
            case StatusObservation.Tombstoned _ ->
                finish(state, new AttemptResult.Fail(AttemptResult.FailCause.AI_DELETED));
            case StatusObservation.SetupFault fault -> defer(state, Duration.ZERO, Optional.of(fault.label()));
            case StatusObservation.Unknown _ -> defer(state, Duration.ZERO, Optional.empty());
        };
    }

    /** profile을 지정한 조회의 판정은 응답의 원본 SHA가 이 revision의 것일 때만 그대로 쓴다(§7 3). */
    private static Step confirmed(State state, Optional<Sha256> answered, Sha256 sourceSha, AttemptResult result) {
        return answered.filter(sourceSha::equals).isPresent() ? finish(state, result) : putAfterStatus(state);
    }

    /** 상태로 판정할 수 없으면 PUT 한 번이 판정한다. */
    private static Step putAfterStatus(State state) {
        return resend(state, Duration.ZERO, Duration.ZERO);
    }

    Step onRegister(State state, RegisterObservation observation) {
        return switch (observation) {
            case RegisterObservation.Ready ready -> finish(state, new AttemptResult.Activate(ready.profile()));
            case RegisterObservation.TimedOut _ -> afterUnknownOutcome(state, Duration.ZERO, resendWait);
            case RegisterObservation.Unreachable _ -> resend(state, resendWait, Duration.ZERO);
            case RegisterObservation.Busy busy -> onBusy(state, busy);
            case RegisterObservation.ServerFault fault -> defer(state, Duration.ZERO, Optional.of(fault.label()));
            case RegisterObservation.SetupFault fault -> defer(state, Duration.ZERO, Optional.of(fault.label()));
            case RegisterObservation.InputRejected rejected ->
                finish(state, new AttemptResult.RejectInput(rejected.facts()));
            case RegisterObservation.Refused refused -> finish(state, new AttemptResult.Fail(refused.cause()));
            case RegisterObservation.Processing processing -> onAlreadyProcessing(state, processing);
        };
    }

    /** 본문에 profile이 없으면 상태를 조회할 수 없다. 폴링을 다 쓴 뒤의 PUT에 온 409는 다시 폴링하지 않는다(§7 6·7). */
    private Step onAlreadyProcessing(State state, RegisterObservation.Processing processing) {
        if (processing.profile().isEmpty()) {
            return defer(state, Duration.ZERO, Optional.empty());
        }
        State known = new State(
                state.putsSent(),
                state.initialGetSent(),
                state.recoveryGetSent(),
                state.pollsSent(),
                processing.profile());
        return known.pollsSent() < pollMax
                ? getStatus(known, Purpose.POLL, pollInterval)
                : defer(known, Duration.ZERO, Optional.empty());
    }

    private Step onBusy(State state, RegisterObservation.Busy busy) {
        Duration retryAfter = busy.retryAfter();
        Duration wait = retryAfter.compareTo(resendWait) > 0 ? retryAfter : resendWait;
        boolean waitableInAttempt = retryAfter.compareTo(MAX_RETRY_AFTER_IN_ATTEMPT) <= 0;
        return switch (busy.resend()) {
            case SEND_AGAIN ->
                waitableInAttempt ? resend(state, wait, retryAfter) : defer(state, retryAfter, Optional.empty());
            case CHECK_FIRST ->
                waitableInAttempt && state.putsSent() < MAX_PUTS
                        ? afterUnknownOutcome(state, wait, wait)
                        : defer(state, retryAfter, Optional.empty());
            case LATER -> defer(state, retryAfter, Optional.empty());
        };
    }

    /** AI에 닿았을 수 있는 PUT 뒤: profile을 알면 상태를 먼저 보고(서버 협의 004), 모르면 같은 PUT을 보낸다. */
    private Step afterUnknownOutcome(State state, Duration checkAfter, Duration resendAfter) {
        return state.profile().isPresent() && !state.recoveryGetSent()
                ? getStatus(state, Purpose.RECOVERY, checkAfter)
                : resend(state, resendAfter, Duration.ZERO);
    }

    /** 남은 PUT 예산이 있으면 {@code after} 뒤 같은 PUT, 없으면 연기 */
    private static Step resend(State state, Duration after, Duration retryAfter) {
        return state.putsSent() < MAX_PUTS ? put(state, after) : defer(state, retryAfter, Optional.empty());
    }

    private static Step defer(State state, Duration retryAfter, Optional<AttemptResult.SetupAlert> alert) {
        return finish(state, new AttemptResult.Defer(AttemptResult.DeferKind.BACKOFF, retryAfter, alert));
    }

    private static AttemptResult resultOf(AiVerdict verdict) {
        return switch (verdict.kind()) {
            case INPUT_REJECTED ->
                new AttemptResult.RejectInput(new AiErrorFacts(
                        0, AiErrorFacts.UNKNOWN, verdict.reason().orElse(AiErrorFacts.UNKNOWN), AiErrorFacts.UNKNOWN));
            case SOURCE_CONFLICT -> new AttemptResult.Fail(AttemptResult.FailCause.SOURCE_CONFLICT);
            case AI_DELETED -> new AttemptResult.Fail(AttemptResult.FailCause.AI_DELETED);
            case FAILED_FINAL -> new AttemptResult.Fail(AttemptResult.FailCause.FAILED_FINAL);
        };
    }

    private static Step put(State state, Duration after) {
        State sent = new State(
                state.putsSent() + 1,
                state.initialGetSent(),
                state.recoveryGetSent(),
                state.pollsSent(),
                state.profile());
        return new Step(sent, new Put(after));
    }

    private static Step getStatus(State state, Purpose purpose, Duration after) {
        State asked = new State(
                state.putsSent(),
                state.initialGetSent() || purpose == Purpose.INITIAL,
                state.recoveryGetSent() || purpose == Purpose.RECOVERY,
                state.pollsSent() + (purpose == Purpose.POLL ? 1 : 0),
                state.profile());
        return new Step(asked, new GetStatus(purpose, after));
    }

    private static Step finish(State state, AttemptResult result) {
        return new Step(state, new Finish(result));
    }

    /** 이 시도에서 지금까지 한 일. {@code profile}은 마지막으로 안 값이다. */
    record State(
            int putsSent, boolean initialGetSent, boolean recoveryGetSent, int pollsSent, Optional<Sha256> profile) {}

    record Step(State state, Action action) {}

    /** AI가 한 번 준 확정 판정. 적용하기 전에 시도 행에 적는다(§7 0). */
    record AiVerdict(Kind kind, Optional<String> reason) {

        /** DB의 {@code ai_verdict} 값이다. */
        enum Kind {
            INPUT_REJECTED,
            SOURCE_CONFLICT,
            AI_DELETED,
            FAILED_FINAL
        }
    }

    sealed interface Action {}

    record Put(Duration after) implements Action {}

    record GetStatus(Purpose purpose, Duration after) implements Action {}

    /** 상태 GET의 예산은 목적마다 따로 센다(§7 9). */
    enum Purpose {
        INITIAL,
        RECOVERY,
        POLL
    }

    record Finish(AttemptResult result) implements Action {}
}
