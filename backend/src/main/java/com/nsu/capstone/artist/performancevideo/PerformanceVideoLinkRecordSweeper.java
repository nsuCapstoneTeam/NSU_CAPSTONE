package com.nsu.capstone.artist.performancevideo;

import java.sql.SQLException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 지운 링크 기록과 신고 처리 기록 중 35일보다 오래된 것을 지운다(17 §6, ADR external_links/01 15번). */
@Slf4j
@Component
@RequiredArgsConstructor
class PerformanceVideoLinkRecordSweeper {

    /** 한 실행이 이어 지우는 묶음의 상한. 한 묶음은 각 표에서 100개까지라 실행 한 번에 10만 개까지 지운다. 남은 기록은 다음 실행이 지운다. */
    private static final int MAX_BATCHES = 1000;

    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final String DEADLOCK_DETECTED = "40P01";

    private final PerformanceVideoLinkRepository repository;

    @Scheduled(
            scheduler = PerformanceVideoLinkSweepConfig.SCHEDULER,
            fixedDelayString = "${performance-video-link.record-sweep-interval:PT1H}",
            initialDelayString = "${performance-video-link.record-sweep-initial-delay:PT1M}")
    void sweep() {
        try {
            for (int batch = 0; batch < MAX_BATCHES; batch++) {
                if (!repository.deleteExpiredRecords().mayHaveMore()) {
                    return;
                }
            }
        } catch (DataAccessException exception) {
            String state = lockFailureState(exception);
            if (state == null) {
                throw exception;
            }
            // 기록 값과 개수는 남기지 않는다(17 §6). 다음 실행이 이어서 지운다.
            log.warn("공연 영상 링크 기록 예약 정리를 멈췄다: SQLState {}", state);
        }
    }

    /** 잠금 대기 초과(55P03)와 교착(40P01)이면 그 SQLState, 아니면 null이다. */
    private static String lockFailureState(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql
                    && (LOCK_NOT_AVAILABLE.equals(sql.getSQLState()) || DEADLOCK_DETECTED.equals(sql.getSQLState()))) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
