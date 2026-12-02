package com.nsu.capstone.admin.artist.domain;

/** 증빙 취소 사유(V12 CHECK와 같은 값). */
public enum EvidenceRevokeReason {
    EVIDENCE_INVALID,
    FACT_CHANGED,
    ARTIST_REQUEST,
    RECORDED_IN_ERROR
}
