package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 17 §2.1 주소 해석. 화면 video-link.test.js의 사례와 계약 §9 "주소 해석"의 사례다. */
class VideoUrlParserTest {

    private static final ParsedVideo YOUTUBE = new ParsedVideo(VideoPlatform.YOUTUBE, "dQw4w9WgXcQ", null);
    private static final ParsedVideo VIMEO = new ParsedVideo(VideoPlatform.VIMEO, "76979871", null);
    private static final ParsedVideo VIMEO_WITH_HASH = new ParsedVideo(VideoPlatform.VIMEO, "76979871", "a1b2c3d4e5");

    static Stream<Arguments> accepted() {
        return Stream.of(
                arguments("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s", YOUTUBE),
                arguments("https://youtu.be/dQw4w9WgXcQ?si=abc", YOUTUBE),
                arguments("https://m.youtube.com/shorts/dQw4w9WgXcQ", YOUTUBE),
                arguments("  https://youtube.com/live/dQw4w9WgXcQ  ", YOUTUBE),
                arguments("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=30s", YOUTUBE),
                arguments("https://www.youtube.com/embed/dQw4w9WgXcQ", YOUTUBE),
                arguments("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ", YOUTUBE),
                arguments("https://youtube.com/?v=dQw4w9WgXcQ", YOUTUBE),
                arguments("https://www.youtube.com/watch?%76=dQw4w9WgXcQ", YOUTUBE),
                arguments("HTTP://YOUTU.BE/dQw4w9WgXcQ", YOUTUBE),
                arguments("\u00A0\t\n https://youtu.be/dQw4w9WgXcQ\uFEFF\u3000", YOUTUBE),
                arguments("https://youtu.be/dQw4w9WgXcQ?si=" + "a".repeat(2048 - 32), YOUTUBE),
                arguments("https://vimeo.com/76979871", VIMEO),
                arguments("https://vimeo.com/76979871/a1b2c3d4e5", VIMEO_WITH_HASH),
                arguments("https://vimeo.com/76979871?h=a1b2c3d4e5", VIMEO_WITH_HASH),
                arguments("https://player.vimeo.com/video/76979871?h=a1b2c3d4e5", VIMEO_WITH_HASH),
                arguments("https://vimeo.com/76979871/NOT-A-HASH", VIMEO));
    }

    @ParameterizedTest
    @MethodSource("accepted")
    void 받는_주소에서_플랫폼과_영상_ID와_해시를_뽑는다(String url, ParsedVideo expected) {
        assertThat(VideoUrlParser.parse(url)).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://example.com/video.mp4",
                "https://www.instagram.com/p/abc/",
                "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
                "youtube.com/watch?v=dQw4w9WgXcQ",
                "ftp://youtu.be/dQw4w9WgXcQ",
                "javascript:alert(1)",
                "https://www.youtube.com/watch?v=short",
                "https://youtu.be/dQw4w9WgXc",
                "https://youtu.be/dQw4w9WgXcQQ",
                "https://vimeo.com/12345",
                "https://vimeo.com/1234567890123",
                "https://youtu.be/dQw4w9W%67XcQ",
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ%0A",
                "https://www.youtube.com/watch?v=dQw4w9WgXc%C3%A9",
                "https:youtu.be/dQw4w9WgXcQ",
                "https://youtu.be\\dQw4w9WgXcQ",
                "https://you\ttu.be/dQw4w9WgXcQ",
                "https://\uFF59\uFF4F\uFF55\uFF54\uFF55.\uFF42\uFF45/dQw4w9WgXcQ",
                "https://player.vimeo.com/76979871",
                "https://www.m.youtube.com/watch?v=dQw4w9WgXcQ",
                "https://youtube.com",
                "https://vimeo.com/123456/../654321",
                "https://www.youtube.com/shorts/./dQw4w9WgXcQ",
                "https://vimeo.com/123456/%2E%2E/654321",
                ""
            })
    void 받지_않는_주소는_해석하지_않는다(String url) {
        assertThat(VideoUrlParser.parse(url)).isEmpty();
    }

    @Test
    void 공백을_지운_뒤_2048자를_넘는_주소는_해석하지_않는다() {
        String url = "https://youtu.be/dQw4w9WgXcQ?si=" + "a".repeat(2049 - 32);

        assertThat(VideoUrlParser.parse(url)).isEmpty();
    }
}
