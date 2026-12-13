package com.nsu.capstone.artist.performancevideo;

/** 주소에서 뽑은 영상(17 §2.1). {@code vimeoHash}는 VIMEO에만 있고 없으면 null이다. */
record ParsedVideo(VideoPlatform platform, String videoId, String vimeoHash) {}
