package com.nsu.capstone.recommendation.result;

/** 지금 들려줄 수 있는 곡. current는 지금의 ACTIVE revision이고, availability는 저장한 revision과 견준 결과다. */
record PlayableAudio(MusicRevision current, RecommendationView.Availability availability) {}
