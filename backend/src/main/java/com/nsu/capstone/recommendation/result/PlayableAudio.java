package com.nsu.capstone.recommendation.result;

import java.util.UUID;

/**
 * 지금 들려줄 수 있는 곡. current는 지금의 ACTIVE revision이고, availability는 저장한 revision과 견준 결과다.
 * artistId는 기록하기 전에 잠글 아티스트다.
 */
record PlayableAudio(UUID artistId, MusicRevision current, RecommendationView.Availability availability) {}
