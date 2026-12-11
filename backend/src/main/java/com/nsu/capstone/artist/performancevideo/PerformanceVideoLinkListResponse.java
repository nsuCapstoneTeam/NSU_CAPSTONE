package com.nsu.capstone.artist.performancevideo;

import java.util.List;

/** 목록 응답 {@code {items}}(17 §3). */
record PerformanceVideoLinkListResponse(List<PerformanceVideoLinkResponse> items) {

    static PerformanceVideoLinkListResponse of(List<PerformanceVideoLink> links) {
        return new PerformanceVideoLinkListResponse(
                links.stream().map(PerformanceVideoLinkResponse::of).toList());
    }
}
