package com.nsu.capstone.artist.performancevideo;

/** 검증을 마친 추가 요청. 제목은 정리한 값이다. */
record PerformanceVideoLinkDraft(ParsedVideo video, String title) {}
