package com.nsu.capstone.admin.artist.domain;

/** 시스템·운영자가 연결을 지운 사유(V10 CHECK와 같은 값). */
public enum ExternalAccountRemovalReason {
    CHANNEL_NOT_PUBLIC,
    UNVERIFIED_30_DAYS,
    TAKEDOWN_RIGHTS,
    TAKEDOWN_IMPERSONATION
}
