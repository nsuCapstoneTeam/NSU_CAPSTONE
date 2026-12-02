package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.UnexpectedRollbackException;

/** 커밋 실패 분류(ADR music_upload/04 §6, §13). */
class CommitOutcomeTest {

    @ParameterizedTest
    @ValueSource(strings = {"23505", "23503", "23514", "40001", "40P01"})
    void 서버가_롤백을_알린_SQLState는_RolledBack이다(String state) {
        assertThat(CommitOutcome.ofFailedCommit(wrapped(fromServer(state)))).isEqualTo(CommitOutcome.ROLLED_BACK);
    }

    @Test
    void 롤백_전용_표시로_커밋이_실패하면_RolledBack이다() {
        assertThat(CommitOutcome.ofFailedCommit(new UnexpectedRollbackException("rollback-only")))
                .isEqualTo(CommitOutcome.ROLLED_BACK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"08006", "25P04", "40003", "57P01", "57P05"})
    void 커밋됐을_수_있는_SQLState는_Unknown이다(String state) {
        assertThat(CommitOutcome.ofFailedCommit(wrapped(fromServer(state)))).isEqualTo(CommitOutcome.UNKNOWN);
    }

    @Test
    void 서버_응답이_없거나_SQLException이_없으면_Unknown이다() {
        SQLException clientOnly = new PSQLException("client", PSQLState.UNIQUE_VIOLATION);

        assertThat(CommitOutcome.ofFailedCommit(wrapped(clientOnly))).isEqualTo(CommitOutcome.UNKNOWN);
        assertThat(CommitOutcome.ofFailedCommit(wrapped(new SQLException("x", "23505"))))
                .isEqualTo(CommitOutcome.UNKNOWN);
        assertThat(CommitOutcome.ofFailedCommit(new IllegalStateException("x"))).isEqualTo(CommitOutcome.UNKNOWN);
    }

    private static PSQLException fromServer(String state) {
        return new PSQLException(new ServerErrorMessage("SERROR\0C" + state + "\0Mfailed\0\0"));
    }

    private static RuntimeException wrapped(Throwable cause) {
        return new TransactionSystemException("commit failed", new IllegalStateException(cause));
    }
}
