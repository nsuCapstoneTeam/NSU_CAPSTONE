package com.nsu.capstone.music;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 원본 음원의 재생 주소(API 02 §2.5, ADR recommendation_generation/03 D3). 재생 권한은 부르는 쪽이 먼저 판정한다.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AudioUrls {

    private final MusicProperties.Playback playback;

    /** 서버의 재생 스위치(music.playback.enabled)가 켜져 있는지 */
    public boolean isEnabled() {
        return playback.enabled();
    }
}
