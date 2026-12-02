package com.nsu.capstone.recommendation.result;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** AI 곡 검색(서버 협의 017). wire 타입은 이 패키지 밖에 보이지 않는다. */
class AiMusicSearch {

    record WireResponse(String resultVersion, List<WireResult> results) {}

    record WireResult(UUID musicId, Long audioRevision, Integer rank, Double musicSimilarity, JsonNode details) {}
}
