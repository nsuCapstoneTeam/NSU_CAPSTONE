package com.nsu.capstone.recommendation.result;

/** 재생 주소 응답 본문(02 §2.5). */
record AudioUrlResponse(String url, String expiresAt, RecommendationView.Availability availability) {

    static AudioUrlResponse of(IssuedAudioUrl issued) {
        return new AudioUrlResponse(
                issued.url().url(),
                RecommendationResponse.timestamp(issued.url().expiresAt()),
                issued.availability());
    }
}
