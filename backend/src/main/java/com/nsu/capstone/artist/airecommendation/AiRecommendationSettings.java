package com.nsu.capstone.artist.airecommendation;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 아티스트의 AI 추천 설정(API 13). */
@Service
@RequiredArgsConstructor
class AiRecommendationSettings {

    private final AiConsentTable table;

    /** 계정 상태를 보지 않는다(API 13 §4). */
    AiRecommendationState get(UUID artistId) {
        return table.read(artistId);
    }
}
