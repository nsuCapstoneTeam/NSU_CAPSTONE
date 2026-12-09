package com.nsu.capstone.artist.airecommendation;

import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** AI 추천 끄기(turnOff)와 같은 순서로 아티스트를 잠근다. 다른 모듈이 동의 상태를 다시 읽기 전에 부른다(ADR recommendation_generation/03 D8). */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AiConsentLocks {

    private final AiConsentTable table;

    /** 계정 행 FOR SHARE 뒤에 동의 키의 공유 잠금을 잡는다. 순서는 끄기와 같다. 잠금은 부른 트랜잭션이 끝날 때 풀린다. 트랜잭션 밖에서 부르면 아무것도 지키지 못해 MANDATORY가 거절한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForRead(UUID artistId) {
        table.lockAccount(artistId);
        table.lockSettingShared(artistId);
    }
}
