package com.nsu.capstone.artist.performancevideo;

import java.util.UUID;

/** 저장된 공연 영상 링크 하나(17 §3). */
record PerformanceVideoLink(UUID id, VideoPlatform platform, String videoId, String vimeoHash, String title) {}
