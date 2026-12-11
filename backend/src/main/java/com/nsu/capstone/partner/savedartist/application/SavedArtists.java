package com.nsu.capstone.partner.savedartist.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.partner.savedartist.repository.SavedArtistTable;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 관심 아티스트 저장·해제(계약 18 §3, §4, §6.2). */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedArtists {

    /** 보이는 저장의 상한(계약 18 §3 4번) */
    static final int LIMIT = 100;

    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final String DEADLOCK_DETECTED = "40P01";

    private final SavedArtistTable table;
    private final AccountWriteAccess accountWriteAccess;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void save(UUID eventPartnerId, UUID artistId) {
        table.limitLockWait();
        try {
            accountWriteAccess.requireActive(eventPartnerId);
            if (!table.lockActiveArtist(artistId)) {
                throw new BusinessException(ErrorCode.ARTIST_NOT_FOUND);
            }
            table.lockEventPartner(eventPartnerId);
            if (table.exists(eventPartnerId, artistId)) {
                return;
            }
            if (table.countVisible(eventPartnerId) >= LIMIT) {
                throw new BusinessException(ErrorCode.SAVED_ARTIST_LIMIT_EXCEEDED);
            }
            table.insert(eventPartnerId, artistId, clock.instant());
        } catch (DataAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 그 저장 행을 지운다. 행이 없어도 끝난다. 대상과 호출자 계정 상태를 보지 않는다(정보주체의 삭제 요구, 계약 18 §4).
     * EVENT_PARTNER별 잠금은 잡지 않는다. 행 잠금은 3초까지만 기다린다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void remove(UUID eventPartnerId, UUID artistId) {
        table.limitLockWait();
        try {
            table.delete(eventPartnerId, artistId);
        } catch (DataAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 잠금 대기 초과(55P03)와 교착(40P01)은 503이다. 나머지는 그대로 올려 500과 오류 로그로 남긴다.
     * 전역 핸들러는 BusinessException을 기록하지 않으므로 여기서 남긴다. 저장 쌍이 로그에 남지 않게 SQLState만 남긴다(계약 18 §7).
     */
    private static RuntimeException translate(DataAccessException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres
                    && (LOCK_NOT_AVAILABLE.equals(postgres.getSQLState())
                            || DEADLOCK_DETECTED.equals(postgres.getSQLState()))) {
                log.warn("관심 아티스트 잠금을 잡지 못했다: SQLState {}", postgres.getSQLState());
                return new BusinessException(ErrorCode.SAVED_ARTIST_BUSY);
            }
        }
        return exception;
    }
}
