package com.nsu.capstone.music;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;

/** 한 시도(점유 한 번)를 실행한다. 다음 행동은 {@link AttemptPolicy}가 정하고 여기서는 그대로 한다(ADR music_upload/06 §7). */
@RequiredArgsConstructor
class AudioRegistrationRun {

    private final AttemptPolicy policy;

    private final RegistrationSendGate gate;

    private final AudioEmbeddingClient ai;

    private final PrivateObjectStore store;

    private final AudioRegistrationTable attempts;

    private final RevisionTransitions transitions;

    /** 트랜잭션 밖의 작업 스레드에서 부른다. */
    void process(ClaimedRevision claimed) {
        switch (attempt(claimed)) {
            case AttemptResult.Activate activate -> transitions.activate(claimed, activate.profile());
            case AttemptResult.Defer defer -> postpone(claimed, defer);
            case AttemptResult.RejectInput _, AttemptResult.Fail _ -> throw new UnsupportedOperationException();
        }
    }

    private void postpone(ClaimedRevision claimed, AttemptResult.Defer defer) {
        switch (defer.kind()) {
            case BACKOFF -> attempts.backOff(claimed, defer.retryAfter());
            case NOT_COUNTED -> attempts.release(claimed);
        }
    }

    private AttemptResult attempt(ClaimedRevision claimed) {
        AttemptPolicy.Step step = policy.start(claimed.profile(), claimed.verdict());
        while (true) {
            switch (step.action()) {
                case AttemptPolicy.Put _ -> step = put(claimed, step.state());
                case AttemptPolicy.GetStatus _ -> step = status(claimed, step.state());
                case AttemptPolicy.Finish finish -> {
                    return finish.result();
                }
            }
        }
    }

    private AttemptPolicy.Step status(ClaimedRevision claimed, AttemptPolicy.State state) {
        return gated(
                claimed,
                state,
                RegistrationSendGate.Call.GET,
                _ -> policy.onStatus(
                        state,
                        claimed.sha256(),
                        ai.status(claimed.ref(), state.profile().orElseThrow())));
    }

    private AttemptPolicy.Step put(ClaimedRevision claimed, AttemptPolicy.State state) {
        VerifiedAudio audio = readSource(claimed);
        return gated(claimed, state, RegistrationSendGate.Call.PUT, allowed -> {
            AudioEmbeddingClient.RegisterReply reply = ai.register(claimed.ref(), audio);
            if (reply.refusedUnprocessed()) {
                attempts.restoreBusy(claimed, allowed.mark().orElseThrow());
            }
            return policy.onRegister(state, reply.observation());
        });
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
            case RegistrationSendGate.GateResult.Unknown _ -> throw new UnsupportedOperationException();
        };
    }

    private static AttemptPolicy.Step unsent(AttemptPolicy.State state, AttemptResult.DeferKind kind) {
        AttemptResult deferred = new AttemptResult.Defer(kind, Duration.ZERO, Optional.empty());
        return new AttemptPolicy.Step(state, new AttemptPolicy.Finish(deferred));
    }

    private VerifiedAudio readSource(ClaimedRevision claimed) {
        SourceRead.Bytes read = (SourceRead.Bytes) store.read(claimed.key(), claimed.sizeBytes());
        return VerifiedAudio.verify(read.content(), claimed.sizeBytes(), claimed.sha256())
                .orElseThrow();
    }
}
