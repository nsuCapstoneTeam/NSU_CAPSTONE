package com.nsu.capstone.music;

import java.util.Objects;
import java.util.stream.Stream;
import org.postgresql.util.PSQLException;
import org.springframework.transaction.UnexpectedRollbackException;

/** 실패한 커밋의 분류. 롤백이 확실할 때만 올린 객체를 지운다(ADR music_upload/04 §6). */
enum CommitOutcome {
    ROLLED_BACK,
    UNKNOWN;

    static CommitOutcome ofFailedCommit(Throwable thrown) {
        if (thrown instanceof UnexpectedRollbackException) {
            return ROLLED_BACK;
        }
        boolean rolledBack = Stream.iterate(thrown, Objects::nonNull, Throwable::getCause)
                .anyMatch(cause -> cause instanceof PSQLException postgres && reportsRollback(postgres));
        return rolledBack ? ROLLED_BACK : UNKNOWN;
    }

    /** 서버가 답한 제약 위반(23xxx), 직렬화 실패, 교착만 롤백이 확실하다. 드라이버가 만든 예외는 믿지 않는다. */
    private static boolean reportsRollback(PSQLException exception) {
        String state = exception.getSQLState();
        return exception.getServerErrorMessage() != null
                && state != null
                && (state.startsWith("23") || state.equals("40001") || state.equals("40P01"));
    }
}
