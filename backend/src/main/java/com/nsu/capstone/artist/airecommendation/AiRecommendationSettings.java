package com.nsu.capstone.artist.airecommendation;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 아티스트의 AI 추천 설정(API 13). */
@Service
@RequiredArgsConstructor
class AiRecommendationSettings {

    private final AiConsentTable table;
    private final AiAnalysisConsentTerm consentTerm;
    private final ArtistWriteAccess writeAccess;
    private final UuidV7Generator ids;
    private final Clock clock;

    /** 계정 상태를 보지 않는다(API 13 §4). */
    AiRecommendationState get(UUID artistId) {
        return table.read(artistId);
    }

    /** 켜기는 언제나 동의다. 계정 확인(users FOR SHARE) → 아티스트 잠금 → 동의 행 순서다(API 13 §5). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    AiRecommendationState turnOn(UUID artistId, AiRecommendationRequest request) {
        table.limitLockWait();
        writeAccess.require(artistId);
        AiRecommendationRequest.TurnOn turnOn = request.toTurnOn();
        if (!consentTerm.isCurrent(turnOn.consentVersion())) {
            // 화면이 보여 준 문구가 지금 문구가 아니다. 최신 문구를 다시 보여 주고 동의를 받아야 한다
            throw new BusinessException(ErrorCode.REQUIRED_TERMS_NOT_AGREED);
        }
        table.lockSetting(artistId);
        AiRecommendationState current = table.read(artistId);
        if (current.isConsentedTo(turnOn.consentVersion())) {
            // 응답을 잃은 재전송이다. revision을 보지 않고 아무것도 바꾸지 않는다(API 13 §2)
            return current;
        }
        if (turnOn.seenRevision() != current.revision()) {
            throw new BusinessException(ErrorCode.AI_RECOMMENDATION_STATE_CHANGED);
        }
        Instant now = clock.instant();
        table.supersedeOpenConsent(artistId, now);
        table.openConsent(ids.generate(), artistId, turnOn.consentVersion(), now);
        table.raiseRevision(artistId);
        return table.read(artistId);
    }

    /** 끄기는 언제나 철회다. 계정 상태로 거절하지 않는다(API 13 §4). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    void turnOff(UUID artistId) {
        table.limitLockWait();
        table.lockAccount(artistId);
        table.lockSetting(artistId);
        table.withdraw(artistId, clock.instant());
    }
}
