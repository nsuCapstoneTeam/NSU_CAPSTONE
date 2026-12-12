package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;

/** 백그라운드 작업이 쓰는 unlessConnectionWaitEnds의 동작을 묶는다(ADR db_timeouts/03 시험 7, NSU-228이 쓴다). */
class MusicTransactionsConnectionWaitTest {

    @Test
    void turnsAConnectionWaitFailureIntoABusinessExceptionWithTheGivenCode() {
        assertThatThrownBy(() -> MusicTransactions.unlessConnectionWaitEnds(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, () -> {
                    throw new CannotCreateTransactionException(
                            "연결을 열지 못했다", new SQLTransientConnectionException("대기 상한 초과"));
                }))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));
    }

    @Test
    void rethrowsOtherExceptionsAsTheyAre() {
        IllegalStateException other = new IllegalStateException("관계없음");

        assertThatThrownBy(() -> MusicTransactions.unlessConnectionWaitEnds(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, () -> {
                    throw other;
                }))
                .isSameAs(other);
    }

    @Test
    void returnsTheUseCaseResultWhenNothingFails() {
        assertThat(MusicTransactions.unlessConnectionWaitEnds(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, () -> "결과"))
                .isEqualTo("결과");
    }
}
