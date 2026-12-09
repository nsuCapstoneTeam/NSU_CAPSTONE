package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;

/** 한 시도(점유 한 번)를 실행한다. 다음 행동은 {@link AttemptPolicy}가 정하고 여기서는 그대로 한다(ADR music_upload/06 §7). */
@Slf4j
@RequiredArgsConstructor
class AudioRegistrationRun {

    private static final Duration CLAIM_WRITE_RETRY_PAUSE = Duration.ofSeconds(1);

    private final AttemptPolicy policy;

    private final RegistrationSendGate gate;

    private final AudioEmbeddingClient ai;

    private final PrivateObjectStore store;

    private final AudioRegistrationTable attempts;

    private final RevisionTransitions transitions;

    private final InputRejections rejections;

    private final RegistrationAlerts alerts;

    private final ActiveNotifier notifier;

    /** 점유가 끝나기 이만큼 전까지만 끝내는 쓰기를 다시 시도한다. 마지막 한 번이 점유 안에 끝나게 하는 여유다(ADR db_timeouts/02 Decision 3). */
    private final Duration deadlineMargin;

    /** 트랜잭션 밖의 작업 스레드에서 부른다. 어떻게 끝나든 결과 한 줄을 남기고 점유를 푼다(§5·§14). */
    void process(ClaimedRevision claimed) {
        try {
            AttemptResult result = attempt(claimed);
            // 끊긴 호출은 예외가 아니라 timeout이나 알 수 없는 답으로 돌아오기도 한다
            if (result instanceof AttemptResult.Defer && Thread.currentThread().isInterrupted()) {
                leaveToExpiry(claimed);
                return;
            }
            logEnding(claimed, carryOut(claimed, result));
        } catch (RuntimeException e) {
            // 전이 밖의 DB 문장이 연결을 기다리다 만 것도 세지 않는다(ADR db_timeouts/02 Decision 3)
            if (Thread.currentThread().isInterrupted() || !waitedForConnection(e)) {
                deferFailed(claimed, e);
                return;
            }
            try {
                logEnding(
                        claimed,
                        release(claimed, Ending.released("error=" + e.getClass().getSimpleName())));
            } catch (RuntimeException releaseFailure) {
                deferFailed(claimed, releaseFailure);
            }
        }
    }

    private void deferFailed(ClaimedRevision claimed, RuntimeException failure) {
        if (Thread.currentThread().isInterrupted()) {
            leaveToExpiry(claimed);
            return;
        }
        Ending ending = new Ending(
                Level.WARN, "DEFERRED", true, "error=" + failure.getClass().getSimpleName());
        try {
            ending = backOff(claimed, Duration.ZERO, ending);
        } finally {
            // 쓰기가 실패해도 원인은 남긴다. 예외 메시지에는 S3 키 같은 값이 담길 수 있어 문장에는 종류만 넣는다. cause의 메시지는 배포 로그 출력기가 뺀다(logging/00)
            logEnding(log.atLevel(ending.level()).setCause(failure), claimed, ending);
        }
    }

    /** 판별 규칙을 따로 두지 않고 helper에 묻는다. helper는 연결 대기일 때만 받은 예외를 다른 예외로 바꿔 던진다. */
    private static boolean waitedForConnection(RuntimeException failure) {
        try {
            MusicTransactions.unlessConnectionWaitEnds(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, () -> {
                throw failure;
            });
            return false;
        } catch (RuntimeException translated) {
            return translated != failure;
        }
    }

    /** 서버가 내려가며 끊은 시도는 실패로 세지 않고 점유가 만료되게 둔다(§5). */
    private void leaveToExpiry(ClaimedRevision claimed) {
        logEnding(claimed, Ending.interrupted());
    }

    private Ending carryOut(ClaimedRevision claimed, AttemptResult result) {
        return switch (result) {
            case AttemptResult.Activate activate ->
                apply(claimed, new Ending(Level.INFO, "ACTIVE", false, ""), AttemptResult.DeferKind.NOT_COUNTED, () -> {
                    RevisionTransitions.Outcome outcome = transitions.activate(claimed, activate.profile());
                    if (outcome == RevisionTransitions.Outcome.APPLIED) {
                        notifier.notifyNow(claimed.ref(), activate.profile());
                    }
                    return outcome;
                });
            case AttemptResult.Defer defer -> {
                String label = defer.alert().map(alert -> "alert=" + alert).orElse("");
                Ending postponed = postpone(claimed, defer.kind(), defer.retryAfter(), label);
                defer.alert().ifPresent(alerts::setupFault);
                yield defer.alert().isPresent() ? postponed.warn("") : postponed;
            }
            case AttemptResult.Fail fail -> {
                AttemptResult.DeferKind ifNotApplied = recordVerdict(claimed, verdictOf(fail.cause()));
                Ending failed = new Ending(Level.WARN, "FAILED", false, "cause=" + fail.cause());
                yield apply(claimed, failed, ifNotApplied, () -> {
                    RevisionTransitions.Outcome outcome = transitions.fail(claimed);
                    alerts.failed(outcome, fail.cause());
                    return outcome;
                });
            }
            case AttemptResult.RejectInput rejected -> {
                recordVerdict(claimed, Optional.of(inputRejected(rejected.facts())));
                AiErrorFacts facts = rejected.facts();
                yield rejectInput(claimed, facts.reason())
                        .warn("httpStatus=%d code=%s reason=%s requestId=%s"
                                .formatted(facts.status(), facts.code(), facts.reason(), facts.requestId()));
            }
        };
    }

    /** 쓰기 허가나 잠금을 기다리다 만 것, 계정이 ACTIVE가 아닌 것, 커밋 결과를 모르는 것은 실패로 세지 않는다(§9·§10). */
    private Ending apply(
            ClaimedRevision claimed,
            Ending applied,
            AttemptResult.DeferKind ifNotApplied,
            Supplier<RevisionTransitions.Outcome> transition) {
        try {
            RevisionTransitions.Outcome outcome = transition.get();
            return outcome == RevisionTransitions.Outcome.APPLIED
                    ? applied
                    : new Ending(Level.INFO, outcome.name(), false, "");
        } catch (BusinessException e) {
            return postpone(claimed, ifNotApplied, Duration.ZERO, "error=" + e.getErrorCode());
        } catch (DuplicateKeyException e) {
            // 후보에서 빠지는 곡이라 만나지 않아야 한다. uk_music_audio_revisions_active가 최종 방어선이다
            return release(claimed, new Ending(Level.ERROR, "ACTIVE_CONFLICT", false, ""));
        }
    }

    private void logEnding(ClaimedRevision claimed, Ending ending) {
        logEnding(log.atLevel(ending.level()), claimed, ending);
    }

    private void logEnding(LoggingEventBuilder line, ClaimedRevision claimed, Ending ending) {
        line.log(
                "AI 음원 등록 시도가 끝났다. musicId={} audioRevision={} result={} attempts={} {}",
                claimed.ref().musicId(),
                claimed.ref().audioRevision(),
                ending.result(),
                claimed.attempts() + (ending.counted() ? 1 : 0),
                ending.detail());
    }

    /**
     * 점유 때 이미 기록돼 있던 판정은 다시 쓰지 않는다. 적용은 기록에 기대지 않아 기록이 실패해도 시도한다.
     * 돌려주는 값은 적용까지 실패했을 때의 연기 종류다. 판정이 남지 않았으면 실패로 센다(§7 0).
     */
    private AttemptResult.DeferKind recordVerdict(ClaimedRevision claimed, Optional<AttemptPolicy.AiVerdict> verdict) {
        if (claimed.verdict().isPresent() || verdict.isEmpty()) {
            return AttemptResult.DeferKind.NOT_COUNTED;
        }
        try {
            attempts.recordVerdict(claimed, verdict.get());
            return AttemptResult.DeferKind.NOT_COUNTED;
        } catch (DataAccessException e) {
            log.warn(
                    "AI 음원 판정을 기록하지 못했다. musicId={} audioRevision={} error={}",
                    claimed.ref().musicId(),
                    claimed.ref().audioRevision(),
                    e.getClass().getSimpleName());
            return AttemptResult.DeferKind.BACKOFF;
        }
    }

    private static AttemptPolicy.AiVerdict inputRejected(AiErrorFacts facts) {
        Optional<String> reason = Optional.of(facts.reason()).filter(known -> !known.equals(AiErrorFacts.UNKNOWN));
        return new AttemptPolicy.AiVerdict(AttemptPolicy.AiVerdict.Kind.INPUT_REJECTED, reason);
    }

    /** 창구도 확인 뒤에 부르고, 창구는 점유를 풀지 않으므로 여기서 푼다(§11). */
    private Ending rejectInput(ClaimedRevision claimed, String reason) {
        return switch (gate.checkRegister(claimed, RegistrationSendGate.Call.WINDOW)) {
            case RegistrationSendGate.GateResult.Allowed _ -> callWindow(claimed, reason);
            case RegistrationSendGate.GateResult.Blocked _ ->
                postpone(claimed, AttemptResult.DeferKind.NOT_COUNTED, Duration.ZERO, "");
            case RegistrationSendGate.GateResult.Unknown _ ->
                postpone(claimed, AttemptResult.DeferKind.BACKOFF, Duration.ZERO, "");
        };
    }

    /** 창구의 예외는 다시 불러도 된다는 뜻이라 실패로 세어 연기한다. 판정이 남아 있어 AI는 다시 부르지 않는다. */
    private Ending callWindow(ClaimedRevision claimed, String reason) {
        InputRejections.Outcome outcome;
        try {
            outcome = rejections.reject(claimed);
        } catch (RuntimeException e) {
            return postpone(
                    claimed,
                    AttemptResult.DeferKind.BACKOFF,
                    Duration.ZERO,
                    "error=" + e.getClass().getSimpleName());
        }
        // 거절한 곡은 다시 점유되지 않아, 해제가 어떻게 끝나든 알리도록 먼저 부른다
        alerts.inputRejected(outcome, reason);
        return release(claimed, new Ending(Level.INFO, "INPUT_REJECTED_" + outcome, false, ""));
    }

    /** 원본 무결성은 AI의 판정이 아니라 기록하지 않는다. */
    private static Optional<AttemptPolicy.AiVerdict> verdictOf(AttemptResult.FailCause cause) {
        Optional<AttemptPolicy.AiVerdict.Kind> kind = switch (cause) {
            case SOURCE_CONFLICT -> Optional.of(AttemptPolicy.AiVerdict.Kind.SOURCE_CONFLICT);
            case AI_DELETED -> Optional.of(AttemptPolicy.AiVerdict.Kind.AI_DELETED);
            case FAILED_FINAL -> Optional.of(AttemptPolicy.AiVerdict.Kind.FAILED_FINAL);
            case SOURCE_INTEGRITY -> Optional.empty();
        };
        return kind.map(recorded -> new AttemptPolicy.AiVerdict(recorded, Optional.empty()));
    }

    private Ending postpone(ClaimedRevision claimed, AttemptResult.DeferKind kind, Duration retryAfter, String detail) {
        return switch (kind) {
            case BACKOFF -> backOff(claimed, retryAfter, new Ending(Level.INFO, "DEFERRED", true, detail));
            case NOT_COUNTED -> release(claimed, Ending.released(detail));
        };
    }

    private Ending release(ClaimedRevision claimed, Ending released) {
        return endClaim(claimed, () -> attempts.release(claimed), released);
    }

    private Ending backOff(ClaimedRevision claimed, Duration retryAfter, Ending deferred) {
        return endClaim(claimed, () -> attempts.backOff(claimed, retryAfter), deferred);
    }

    /**
     * 점유를 끝내는 쓰기는 모두 여기를 지난다. DB 연결 대기로 실패하면 정한 쓰기를 바꾸지 않고 점유가 끝나기 {@code deadline-margin} 전까지
     * 같은 점유 토큰으로 다시 쓰고, 그래도 안 되면 점유 만료에 맡긴다(§9). 이미 그 시각이 지났으면 한 번 쓰고 실패하면 포기한다. 연결 대기가 아닌 실패는 그대로 올라간다.
     */
    private Ending endClaim(ClaimedRevision claimed, Runnable write, Ending written) {
        while (true) {
            try {
                MusicTransactions.unlessConnectionWaitEnds(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, () -> {
                    write.run();
                    return null;
                });
                return written;
            } catch (BusinessException e) {
                if (claimed.leaseEnd().remainingMillis() <= deadlineMargin.toMillis()) {
                    return written.pending();
                }
                try {
                    pause(CLAIM_WRITE_RETRY_PAUSE);
                } catch (IllegalStateException interrupted) {
                    // 서버가 내려가며 끊으면 leaveToExpiry처럼 점유 만료에 맡긴다(§5)
                    return Ending.interrupted();
                }
            }
        }
    }

    private AttemptResult attempt(ClaimedRevision claimed) {
        AttemptPolicy.Step step = policy.start(claimed.profile(), claimed.verdict());
        // 원본은 첫 PUT 직전에 한 번 읽고 재전송은 같은 바이트를 보낸다
        VerifiedAudio audio = null;
        while (true) {
            switch (step.action()) {
                case AttemptPolicy.Put put -> {
                    pause(put.after());
                    if (audio == null) {
                        SourceRead read = store.read(claimed.key(), claimed.sizeBytes());
                        audio = verified(claimed, read).orElse(null);
                        if (audio == null) {
                            return unsendable(read);
                        }
                    }
                    step = send(claimed, step.state(), audio);
                }
                case AttemptPolicy.GetStatus get -> {
                    pause(get.after());
                    step = status(claimed, step.state());
                }
                case AttemptPolicy.Finish finish -> {
                    return finish.result();
                }
            }
        }
    }

    private static Optional<VerifiedAudio> verified(ClaimedRevision claimed, SourceRead read) {
        return read instanceof SourceRead.Bytes(byte[] content)
                ? VerifiedAudio.verify(content, claimed.sizeBytes(), claimed.sha256())
                : Optional.empty();
    }

    /** 보낼 원본이 없을 때의 결과. 읽었는데 기록과 다르면 저장된 원본이 업로드한 파일이 아니다. */
    private static AttemptResult unsendable(SourceRead read) {
        return switch (read) {
            case SourceRead.Bytes _, SourceRead.Oversized _ ->
                new AttemptResult.Fail(AttemptResult.FailCause.SOURCE_INTEGRITY);
            case SourceRead.Unavailable _, SourceRead.Failed _ ->
                deferred(AttemptResult.DeferKind.BACKOFF, Optional.of(AttemptResult.SetupAlert.SOURCE_READ));
            case SourceRead.TimedOut _ -> deferred(AttemptResult.DeferKind.BACKOFF, Optional.empty());
        };
    }

    private static AttemptResult deferred(AttemptResult.DeferKind kind, Optional<AttemptResult.SetupAlert> alert) {
        return new AttemptResult.Defer(kind, Duration.ZERO, alert);
    }

    private static void pause(Duration wait) {
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("AI 등록 시도가 중단됐다", e);
        }
    }

    private AttemptPolicy.Step status(ClaimedRevision claimed, AttemptPolicy.State state) {
        return gated(claimed, state, RegistrationSendGate.Call.GET, _ -> {
            StatusObservation seen = ai.status(claimed.ref(), state.profile().orElseThrow());
            if (seen instanceof StatusObservation.Processing) {
                gate.holdBusy(claimed);
            }
            AttemptPolicy.Step next = policy.onStatus(state, claimed.sha256(), seen);
            if (confirmsEnd(next)) {
                gate.clearBusy(claimed);
            }
            return next;
        });
    }

    /** 상태 조회로 곧바로 끝낼 판정이 나오는 것은 처리가 끝났음을 확인한 답뿐이다. */
    private static boolean confirmsEnd(AttemptPolicy.Step step) {
        return step.action() instanceof AttemptPolicy.Finish(AttemptResult result)
                && !(result instanceof AttemptResult.Defer);
    }

    private AttemptPolicy.Step send(ClaimedRevision claimed, AttemptPolicy.State state, VerifiedAudio audio) {
        return gated(claimed, state, RegistrationSendGate.Call.PUT, allowed -> {
            AudioEmbeddingClient.RegisterReply reply = ai.register(claimed.ref(), audio);
            if (reply.refusedUnprocessed()) {
                restoreBusy(claimed, allowed.mark().orElseThrow());
            }
            switch (reply.observation()) {
                case RegisterObservation.Processing processing -> {
                    gate.holdBusy(claimed);
                    processing.profile().ifPresent(profile -> attempts.rememberProfile(claimed, profile));
                }
                case RegisterObservation.Ready ready -> {
                    gate.clearBusy(claimed);
                    ready.profile().ifPresent(profile -> attempts.rememberProfile(claimed, profile));
                }
                default -> {}
            }
            return policy.onRegister(state, reply.observation());
        });
    }

    /**
     * DB 연결 대기로 되돌리지 못해도 AI의 답대로 간다. 여기서 끊으면 해제로 끝나 AI가 준 {@code Retry-After}를 잃는다. 표시는 게이트가 쓴 기한까지
     * 남는다(ADR db_timeouts/02 Decision 3).
     */
    private void restoreBusy(ClaimedRevision claimed, RegistrationSendGate.BusyMark mark) {
        try {
            attempts.restoreBusy(claimed, mark);
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted() || !waitedForConnection(e)) {
                throw e;
            }
            log.warn(
                    "AI 처리 중 표시를 되돌리지 못해 기한까지 둔다. musicId={} audioRevision={} error={}",
                    claimed.ref().musicId(),
                    claimed.ref().audioRevision(),
                    e.getClass().getSimpleName());
        }
    }

    /** 모든 HTTP 호출 직전에 확인하고, 허락할 때만 {@code send}를 부른다(§6). */
    private AttemptPolicy.Step gated(
            ClaimedRevision claimed,
            AttemptPolicy.State state,
            RegistrationSendGate.Call call,
            Function<RegistrationSendGate.GateResult.Allowed, AttemptPolicy.Step> send) {
        return switch (gate.checkRegister(claimed, call)) {
            case RegistrationSendGate.GateResult.Allowed allowed -> send.apply(allowed);
            case RegistrationSendGate.GateResult.Blocked _ -> unsent(state, AttemptResult.DeferKind.NOT_COUNTED);
            case RegistrationSendGate.GateResult.Unknown _ -> unsent(state, AttemptResult.DeferKind.BACKOFF);
        };
    }

    private static AttemptPolicy.Step unsent(AttemptPolicy.State state, AttemptResult.DeferKind kind) {
        return new AttemptPolicy.Step(state, new AttemptPolicy.Finish(deferred(kind, Optional.empty())));
    }

    /** 시도가 끝날 때 남기는 한 줄의 내용. {@code counted}는 이번 시도를 실패로 셌는지다. */
    private record Ending(Level level, String result, boolean counted, String detail) {

        private static Ending interrupted() {
            return new Ending(Level.INFO, "INTERRUPTED", false, "");
        }

        private static Ending released(String detail) {
            return new Ending(Level.INFO, "RELEASED", false, detail);
        }

        /** 점유를 끝내는 쓰기를 하지 못해 센 것이 없다. 남기려던 결과는 {@code intended}에 둔다. */
        private Ending pending() {
            Level pendingLevel = level == Level.ERROR ? level : Level.WARN;
            return new Ending(pendingLevel, "RELEASE_PENDING", false, (detail + " intended=" + result).strip());
        }

        private Ending warn(String more) {
            return new Ending(Level.WARN, result, counted, (detail + " " + more).strip());
        }
    }
}
