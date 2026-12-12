package com.nsu.capstone.global.text;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 검색어를 LIKE 패턴으로 바꾸는 규칙(ADR board_posts/03 결정 2·"검색어 규칙"의 이스케이프). */
class LikePatternTest {

    @Test
    void 퍼센트_밑줄_역슬래시는_와일드카드가_아니라_글자로_바뀐다() {
        assertThat(LikePattern.containing("100%_a\\b").getValue()).isEqualTo("%100\\%\\_a\\\\b%");
    }
}
