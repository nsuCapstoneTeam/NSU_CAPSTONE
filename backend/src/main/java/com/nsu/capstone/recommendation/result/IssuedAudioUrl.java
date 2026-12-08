package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.music.SignedAudioUrl;

/** 발급한 재생 주소. 주소는 {@link SignedAudioUrl}의 toString이 가린다. */
record IssuedAudioUrl(SignedAudioUrl url, RecommendationView.Availability availability) {}
