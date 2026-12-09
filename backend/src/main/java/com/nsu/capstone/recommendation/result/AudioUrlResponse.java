package com.nsu.capstone.recommendation.result;

/** 재생 주소 응답 본문(02 §2.5). */
record AudioUrlResponse(String url, String expiresAt, RecommendationView.Availability availability) {

    static AudioUrlResponse of(IssuedAudioUrl issued) {
        return new AudioUrlResponse(
                issued.url().url(),
                RecommendationResponse.timestamp(issued.url().expiresAt()),
                issued.availability());
    }

    /** 응답 객체가 로그에 찍혀도 주소는 남지 않게 한다. */
    @Override
    public String toString() {
        return "AudioUrlResponse[url=<masked>, expiresAt=" + expiresAt + ", availability=" + availability + "]";
    }
}
