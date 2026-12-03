package com.nsu.capstone.music;

/** 서버가 파일에서 직접 확인한 음원의 형식과 길이 */
record AudioFacts(AudioFormat format, long durationMicros) {}
