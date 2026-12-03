package com.nsu.capstone.music;

import java.util.List;
import lombok.RequiredArgsConstructor;

/** 020 ACTIVE 통지(ADR music_upload/06 §12) */
@RequiredArgsConstructor
class ActiveNotifier {

    private final boolean enabled;

    private final RegistrationSendGate gate;

    private final AudioEmbeddingClient ai;

    private final AudioRegistrationTable attempts;

    private final RegistrationAlerts alerts;

    /** 통지 대기를 {@code limit}개까지 잡는다. */
    List<ActiveRevision> claimDue(int limit) {
        return attempts.claimNotifications(limit);
    }

    void send(ActiveRevision due) {
        if (gate.checkNotify(due.ref()) instanceof RegistrationSendGate.GateResult.Allowed) {
            deliver(due);
        }
    }

    private void deliver(ActiveRevision due) {
        if (ai.notifyActive(due.ref(), due.profile()) == AudioEmbeddingClient.NotifyOutcome.ACKNOWLEDGED) {
            attempts.markNotified(due.ref());
        }
    }

    record ActiveRevision(RevisionRef ref, Sha256 profile) {}
}
