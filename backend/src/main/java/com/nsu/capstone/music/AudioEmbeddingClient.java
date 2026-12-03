package com.nsu.capstone.music;

/** AI 음원 서버 호출(ADR music_upload/06 §3·§13). 실패는 예외가 아니라 관찰로 돌려준다. */
interface AudioEmbeddingClient {

    RegisterReply register(RevisionRef ref, VerifiedAudio audio);

    /** profile을 지정한 상태 조회 */
    StatusObservation status(RevisionRef ref, Sha256 profile);

    /** 020 ACTIVE 통지 */
    NotifyOutcome notifyActive(RevisionRef ref, Sha256 profile);

    enum NotifyOutcome {
        ACKNOWLEDGED,
        /** 다음 sweep이 다시 보낸다 */
        RETRY_LATER,
        /** 다시 보내되 설정 오류로 알린다 */
        REJECTED
    }

    /** {@code refusedUnprocessed}는 이번 PUT을 AI가 처리하지 않는 것이 확실하다는 뜻이다. 처리 시작 전에 거절됐거나 닿지 않았다(§5). */
    record RegisterReply(RegisterObservation observation, boolean refusedUnprocessed) {}
}
