package com.nsu.capstone.music;

/** AI의 입력 거절을 곡에 반영하는 창구로 가는 길(ADR music_upload/06 §11). 예외는 다시 불러도 된다는 뜻이다. */
interface InputRejections {

    /** {@code claimed}의 토큰까지 넘겨, 창구가 없는 동안의 구현이 점유를 잃은 작업자의 거절을 버릴 수 있게 한다. */
    Outcome reject(ClaimedRevision claimed);

    enum Outcome {
        DELETED,
        KEPT,
        NOT_APPLICABLE
    }
}
