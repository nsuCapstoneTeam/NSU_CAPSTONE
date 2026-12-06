package com.nsu.capstone.music;

import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 020 ACTIVE 통지(ADR music_upload/06 §12) */
@Slf4j
@RequiredArgsConstructor
class ActiveNotifier {

    private final boolean enabled;

    private final RegistrationSendGate gate;

    private final AudioEmbeddingClient ai;

    private final AudioRegistrationTable attempts;

    private final RegistrationAlerts alerts;

    /** {@code activate}를 커밋한 작업 스레드가 바로 한 번 보낸다. profile이 없으면 통지 대기가 아니다. */
    void notifyNow(RevisionRef ref, Optional<Sha256> profile) {
        if (enabled) {
            profile.ifPresent(known -> send(new ActiveRevision(ref, known)));
        }
    }

    /** 통지 대기를 {@code limit}개까지 잡는다. */
    List<ActiveRevision> claimDue(int limit) {
        return enabled ? attempts.claimNotifications(limit) : List.of();
    }

    /** 예외를 올리지 않는다. 끝내지 못한 곡은 잡아 둔 시각이 지나면 sweep이 다시 보낸다. */
    void send(ActiveRevision due) {
        try {
            if (gate.checkNotify(due.ref()) instanceof RegistrationSendGate.GateResult.Allowed) {
                deliver(due);
            }
        } catch (RuntimeException e) {
            // 예외 메시지에는 내부 값이 담길 수 있어 종류만 남긴다
            log.warn(
                    "AI 음원 ACTIVE 통지를 끝내지 못했다. musicId={} audioRevision={} error={}",
                    due.ref().musicId(),
                    due.ref().audioRevision(),
                    e.getClass().getSimpleName());
        }
    }

    private void deliver(ActiveRevision due) {
        switch (ai.notifyActive(due.ref(), due.profile())) {
            case ACKNOWLEDGED -> attempts.markNotified(due.ref());
            case RETRY_LATER -> attempts.backOffNotification(due.ref());
            case REJECTED -> {
                attempts.backOffNotification(due.ref());
                alerts.setupFault(AttemptResult.SetupAlert.NOTIFY_REJECTED);
            }
        }
    }

    record ActiveRevision(RevisionRef ref, Sha256 profile) {}
}
