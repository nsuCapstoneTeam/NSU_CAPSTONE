package com.nsu.capstone.music;

/** AI 음원 서버 호출(ADR music_upload/06 §3·§13). 실패는 예외가 아니라 관찰로 돌려준다. */
interface AudioEmbeddingClient {

    RegisterObservation register(RevisionRef ref, VerifiedAudio audio);

    /** profile을 지정한 상태 조회 */
    StatusObservation status(RevisionRef ref, Sha256 profile);
}
