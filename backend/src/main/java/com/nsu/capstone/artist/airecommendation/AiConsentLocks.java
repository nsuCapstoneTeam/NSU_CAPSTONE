package com.nsu.capstone.artist.airecommendation;

import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** AI 추천 끄기(turnOff)와 같은 순서로 아티스트를 잠근다. 다른 모듈이 동의 상태를 다시 읽기 전에 부른다(ADR recommendation_generation/03 D8). */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AiConsentLocks {

    private final AiConsentTable table;

    public void lockForRead(UUID artistId) {
        table.lockSettingShared(artistId);
    }
}
