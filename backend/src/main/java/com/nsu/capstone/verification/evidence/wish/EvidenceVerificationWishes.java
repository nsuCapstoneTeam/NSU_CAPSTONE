package com.nsu.capstone.verification.evidence.wish;

import static com.nsu.capstone.trust.profile.domain.VerificationType.BUSINESS_REGISTRATION;
import static com.nsu.capstone.trust.profile.domain.VerificationType.OFFICIAL_ACTIVITY;
import static com.nsu.capstone.trust.profile.domain.VerificationType.PERFORMANCE_PARTICIPATION;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.trust.profile.domain.VerificationType;
import java.time.Clock;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 희망 항목의 조회·저장·삭제(계약 21). 이 패키지 밖에서 부르지 않는다. */
@Service
@RequiredArgsConstructor
class EvidenceVerificationWishes {

    private final EvidenceVerificationWishTable table;
    private final ArtistWriteAccess artistWriteAccess;
    private final Clock clock;

    /** 받는 값. 응답 순서는 VerificationType 선언 순서(01 §4.3)다. */
    static final Set<VerificationType> WISHABLE =
            EnumSet.of(BUSINESS_REGISTRATION, PERFORMANCE_PARTICIPATION, OFFICIAL_ACTIVITY);

    /** 정확히 세 값만 받는다(대소문자 구분). 받은 값은 응답과 로그에 넣지 않는다(계약 21 §7). */
    static VerificationType parse(String raw) {
        return WISHABLE.stream()
                .filter(type -> type.name().equals(raw))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_VERIFICATION_TYPE));
    }

    List<Wish> list(UUID artistId) {
        return table.findByArtist(artistId).stream()
                .sorted(Comparator.comparing(Wish::verificationType))
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    void delete(UUID artistId, VerificationType type) {
        table.delete(artistId, type);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    void save(UUID artistId, VerificationType type) {
        artistWriteAccess.require(artistId);
        table.insertIfAbsent(artistId, type, clock.instant());
    }
}
