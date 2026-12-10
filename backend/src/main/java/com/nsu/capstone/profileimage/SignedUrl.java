package com.nsu.capstone.profileimage;

import java.time.Instant;

/** @param reusableUntil 이 시각까지만 S3가 받아 준다. 주소 만료와 서명에 쓴 자격 증명의 만료 중 이른 시각 */
record SignedUrl(String url, Instant reusableUntil) {

    @Override
    public String toString() {
        return "SignedUrl[가림, reusableUntil=" + reusableUntil + "]";
    }
}
