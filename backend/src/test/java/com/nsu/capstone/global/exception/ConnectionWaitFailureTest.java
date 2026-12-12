package com.nsu.capstone.global.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.CannotCreateTransactionException;

class ConnectionWaitFailureTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void captureLog() {
        logger = (Logger) LoggerFactory.getLogger(ConnectionWaitFailure.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void theConnectionWaitExceptionItselfIsAConnectionWaitFailure() {
        assertThat(ConnectionWaitFailure.isCauseOf(new SQLTransientConnectionException("대기 상한 초과")))
                .isTrue();
    }

    @Test
    void anExceptionWrappingItDeepInsideTheCauseChainIsAConnectionWaitFailure() {
        Throwable wrapped = new CannotCreateTransactionException(
                "연결을 열지 못했다", new IllegalStateException("중간", new SQLTransientConnectionException("대기 상한 초과")));

        assertThat(ConnectionWaitFailure.isCauseOf(wrapped)).isTrue();
    }

    @Test
    void aCyclicCauseChainEndsWithoutAMatch() {
        RuntimeException first = new RuntimeException("첫째");
        RuntimeException second = new RuntimeException("둘째", first);
        first.initCause(second);

        boolean result = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> ConnectionWaitFailure.isCauseOf(first));

        assertThat(result).isFalse();
    }

    @Test
    void aFailureWithoutAPoolRecordedCauseIsOneWarnLineWithOnlyTheClassNameChain() {
        Throwable failure = new CannotCreateTransactionException(
                "민감한 메시지", new SQLTransientConnectionException("HikariPool-1 - 풀 상태 메시지"));

        ConnectionWaitFailure.log(failure);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .isEqualTo("DB 연결 대기 상한을 넘겨 503으로 응답했다: "
                        + "CannotCreateTransactionException > SQLTransientConnectionException");
        assertThat(event.getThrowableProxy()).isNull();
    }

    @Test
    void aFailureWithAPoolRecordedCauseIsOneErrorLineWithTheStack() {
        SQLException recorded = new SQLException("최근 연결 오류");
        Throwable failure =
                new CannotCreateTransactionException("바깥", new SQLTransientConnectionException("대기 상한 초과", recorded));

        ConnectionWaitFailure.log(failure);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains("풀에 최근 연결 오류가 기록돼 있어 503으로 응답했다");
        assertThat(event.getThrowableProxy()).isNotNull();
        assertThat(event.getThrowableProxy().getClassName())
                .isEqualTo(CannotCreateTransactionException.class.getName());
    }

    @Test
    void anExceptionWithoutAConnectionWaitFailureInItsChainIsLoggedAsAnErrorWithTheStack() {
        ConnectionWaitFailure.log(new IllegalStateException("관계없음"));

        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.ERROR);
        assertThat(appender.list.get(0).getThrowableProxy()).isNotNull();
    }

    @Test
    void nullAndUnrelatedExceptionsAreNotConnectionWaitFailures() {
        assertThat(ConnectionWaitFailure.isCauseOf(null)).isFalse();
        assertThat(ConnectionWaitFailure.isCauseOf(new IllegalStateException("관계없음", new RuntimeException())))
                .isFalse();
    }
}
