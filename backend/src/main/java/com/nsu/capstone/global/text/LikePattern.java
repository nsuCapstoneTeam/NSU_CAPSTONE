package com.nsu.capstone.global.text;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.repository.query.EscapeCharacter;

/** 이스케이프한 LIKE 패턴. 검색어를 패턴으로 쓰는 쪽이 날 문자열을 받지 못하게 하는 타입이다. */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class LikePattern {

    private final String value;

    public static LikePattern containing(String text) {
        return new LikePattern("%" + EscapeCharacter.DEFAULT.escape(text) + "%");
    }
}
