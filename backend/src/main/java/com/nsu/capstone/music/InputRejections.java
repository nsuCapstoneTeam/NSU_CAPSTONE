package com.nsu.capstone.music;

/** AI의 입력 거절을 곡에 반영하는 창구로 가는 길(ADR music_upload/06 §11). 예외는 다시 불러도 된다는 뜻이다. */
interface InputRejections {

    Outcome reject(ClaimedRevision claimed);

    enum Outcome {
        DELETED,
        KEPT,
        NOT_APPLICABLE
    }
}
