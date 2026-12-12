package com.nsu.capstone.artist.performancevideo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 공연 영상 링크 하나의 응답(17 §3). {@code url}은 저장 값으로 만든다. */
record PerformanceVideoLinkResponse(
        String id,
        VideoPlatform platform,
        String videoId,
        @Schema(types = {"string", "null"}) String vimeoHash,
        String title,
        String url) {

    static PerformanceVideoLinkResponse of(PerformanceVideoLink link) {
        return new PerformanceVideoLinkResponse(
                link.id().toString(),
                link.platform(),
                link.videoId(),
                link.vimeoHash(),
                link.title(),
                link.platform().url(link.videoId(), link.vimeoHash()));
    }
}
