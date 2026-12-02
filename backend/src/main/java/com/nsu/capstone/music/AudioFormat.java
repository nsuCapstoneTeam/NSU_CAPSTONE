package com.nsu.capstone.music;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 받는 음원 형식. 저장소에 올릴 때의 Content-Type은 서버가 판별한 형식에서 정한다. */
@Getter
@RequiredArgsConstructor
enum AudioFormat {
    MP3("audio/mpeg");

    private final String contentType;
}
