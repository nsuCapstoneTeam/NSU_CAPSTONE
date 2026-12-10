package com.nsu.capstone.music.domain;

/**
 * 곡의 권리 근거(API 04 §1.1 {@code rights.basis}).
 */
public enum RightsBasis {
    DECLARED,
    VERIFIED,
    /** 시연 서버에서 팀이 시드로 만든 곡. 아무도 신고·동의하지 않았다. */
    DEMO_SEED
}
