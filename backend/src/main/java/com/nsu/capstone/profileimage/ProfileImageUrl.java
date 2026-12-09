package com.nsu.capstone.profileimage;

import com.fasterxml.jackson.annotation.JsonValue;

/** 서명 주소. JSON에는 문자열 하나로 나가고 toString은 주소를 가린다. 응답 record의 칸 타입으로 쓴다. */
public record ProfileImageUrl(@JsonValue String value) {

    @Override
    public String toString() {
        return "ProfileImageUrl[가림]";
    }
}
