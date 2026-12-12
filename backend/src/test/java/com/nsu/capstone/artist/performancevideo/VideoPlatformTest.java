package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 17 §3 불변식: 응답 url은 저장 값으로 만든 세 모양뿐이다. */
class VideoPlatformTest {

    @Test
    void YouTube는_watch_주소다() {
        assertThat(VideoPlatform.YOUTUBE.url("dQw4w9WgXcQ", null))
                .isEqualTo("https://www.youtube.com/watch?v=dQw4w9WgXcQ");
    }

    @Test
    void Vimeo는_해시가_없으면_번호_주소다() {
        assertThat(VideoPlatform.VIMEO.url("76979871", null)).isEqualTo("https://vimeo.com/76979871");
    }

    @Test
    void Vimeo는_해시가_있으면_번호와_해시_주소다() {
        assertThat(VideoPlatform.VIMEO.url("76979871", "a1b2c3d4e5"))
                .isEqualTo("https://vimeo.com/76979871/a1b2c3d4e5");
    }
}
