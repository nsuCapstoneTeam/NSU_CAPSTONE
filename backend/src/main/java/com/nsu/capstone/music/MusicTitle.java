package com.nsu.capstone.music;

import com.nsu.capstone.global.text.UserText;

/** 곡 제목. 앞뒤 공백을 지운 값이다. */
record MusicTitle(String value) {

    private static final int MAX_LENGTH = 100;

    /** 앞뒤 공백을 지운 뒤 1~100자가 아니면 VALIDATION_ERROR다. */
    static MusicTitle of(String raw) {
        return new MusicTitle(UserText.required(raw, MAX_LENGTH));
    }
}
