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
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 희망 항목의 조회·저장·삭제(계약 21). 이 패키지 밖에서 부르지 않는다. */
@Slf4j
@Service
@RequiredArgsConstructor
class EvidenceVerificationWishes {

    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final String DEADLOCK_DETECTED = "40P01";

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
        table.limitLockWait();
        try {
            table.delete(artistId, type);
        } catch (DataAccessException exception) {
            throw translate(exception);
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    void save(UUID artistId, VerificationType type) {
        table.limitLockWait();
        try {
            artistWriteAccess.require(artistId);
            table.insertIfAbsent(artistId, type, clock.instant());
        } catch (DataAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 잠금 대기 초과(55P03)와 교착(40P01)은 503이다. 나머지는 그대로 올려 500과 오류 로그로 남긴다.
     * 전역 핸들러는 BusinessException을 기록하지 않으므로 여기서 남긴다. 누가 무엇을 희망했는지 로그에 남지 않게 SQLState만 남긴다(계약 21 §7).
     */
    private static RuntimeException translate(DataAccessException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres
                    && (LOCK_NOT_AVAILABLE.equals(postgres.getSQLState())
                            || DEADLOCK_DETECTED.equals(postgres.getSQLState()))) {
                log.warn("증빙 확인 희망 항목 잠금을 잡지 못했다: SQLState {}", postgres.getSQLState());
                return new BusinessException(ErrorCode.EVIDENCE_VERIFICATION_WISH_BUSY);
            }
        }
        return exception;
    }
}
