package com.nsu.capstone.recommendation.result;

import java.util.UUID;

/**
 * 지금 들려줄 수 있는 곡. stored는 추천 결과에 저장한 revision, current는 지금의 ACTIVE revision이고, availability는 둘을 견준
 * 결과다. artistId는 기록하기 전에 잠글 아티스트다.
 */
record PlayableAudio(
        UUID artistId, MusicRevision stored, MusicRevision current, RecommendationView.Availability availability) {}
