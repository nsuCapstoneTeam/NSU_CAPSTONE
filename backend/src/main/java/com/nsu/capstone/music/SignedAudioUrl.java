package com.nsu.capstone.music;

import java.time.Instant;

/** 서명한 재생 주소와 그 발급·만료 시각. 주소는 toString에 남기지 않는다(ADR recommendation_generation/03 D11). */
public record SignedAudioUrl(String url, Instant issuedAt, Instant expiresAt) {

    @Override
    public String toString() {
        return "SignedAudioUrl[url=<masked>, issuedAt=" + issuedAt + ", expiresAt=" + expiresAt + "]";
    }
}
