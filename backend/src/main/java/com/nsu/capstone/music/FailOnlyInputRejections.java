package com.nsu.capstone.music;

import lombok.RequiredArgsConstructor;

/** NSU-205의 창구가 아직 없어 곡을 지우지 않고 revision만 FAILED로 둔다. */
@RequiredArgsConstructor
class FailOnlyInputRejections implements InputRejections {

    private final RevisionTransitions transitions;

    @Override
    public Outcome reject(ClaimedRevision claimed) {
        return switch (transitions.fail(claimed)) {
            case APPLIED -> Outcome.KEPT;
            case NOT_APPLICABLE, LEASE_LOST -> Outcome.NOT_APPLICABLE;
        };
    }
}
