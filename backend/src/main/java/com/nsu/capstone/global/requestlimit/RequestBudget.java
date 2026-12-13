package com.nsu.capstone.global.requestlimit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 로그인 사용자 쓰기의 요청 한도 목록(ADR user_request_limit/00 Decision). 컨트롤러는 {@link UserRequestLimit}으로 하나를 고른다.
 * Redis 키 조각은 {@link #name()}이다. 숫자는 설정({@code config/user-request-limit.properties})에 있다.
 */
@Getter
@RequiredArgsConstructor
public enum RequestBudget {
    EVENT_REGISTRATION(OutagePolicy.MEMORY_FALLBACK),
    EVENT_CHANGE(OutagePolicy.MEMORY_FALLBACK),
    PROFILE(OutagePolicy.MEMORY_FALLBACK),
    ARTIST_SCHEDULE(OutagePolicy.MEMORY_FALLBACK),
    COMMENT(OutagePolicy.MEMORY_FALLBACK),
    BOARD_POST(OutagePolicy.MEMORY_FALLBACK),
    EXTERNAL_ACCOUNT(OutagePolicy.REJECT),
    MUSIC(OutagePolicy.MEMORY_FALLBACK),
    IDENTITY_VERIFICATION(OutagePolicy.REJECT),
    RECOMMENDATION(OutagePolicy.REJECT),
    INSTANT_RECOMMENDATION(OutagePolicy.REJECT),
    AUDIO_URL(OutagePolicy.MEMORY_FALLBACK),
    SAVED_ARTIST(OutagePolicy.MEMORY_FALLBACK),
    PERFORMANCE_VIDEO_LINK(OutagePolicy.MEMORY_FALLBACK),
    OFFER(OutagePolicy.MEMORY_FALLBACK),
    EVIDENCE_VERIFICATION_WISH(OutagePolicy.MEMORY_FALLBACK),
    WITHDRAWAL(OutagePolicy.MEMORY_FALLBACK);

    private final OutagePolicy outagePolicy;
}
