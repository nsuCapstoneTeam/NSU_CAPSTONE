package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/** 작성·답글·수정·삭제의 로그에는 본문과 이름이 남지 않는다. 사용자 id만 남는다(10 행사 댓글 API §9). */
class CommentLogIntegrationTest extends CommentIntegrationTestBase {

    private static final String WRITE_BODY = "비밀본문마커-작성";
    private static final String REPLY_BODY = "비밀본문마커-답글";
    private static final String EDIT_BODY = "비밀본문마커-수정";
    private static final String BUSY_BODY = "비밀본문마커-잠금";
    private static final String NAME = "비밀이름마커";
    private static final String ORGANIZATION = "비밀소속마커";

    @Autowired
    DataSource dataSource;

    private ListAppender<ILoggingEvent> appender;
    private Logger rootLogger;
    private Logger appLogger;
    private Level previousLevel;

    @BeforeEach
    void captureLogs() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        appender = new ListAppender<>();
        appender.setContext(context);
        appender.start();
        rootLogger = context.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLogger.addAppender(appender);
        // 운영에서 꺼진 단계의 로그에도 본문이 없어야 하므로 우리 패키지는 가장 낮은 단계까지 연다
        appLogger = context.getLogger("com.nsu.capstone");
        previousLevel = appLogger.getLevel();
        appLogger.setLevel(Level.TRACE);
    }

    @AfterEach
    void releaseLogs() {
        rootLogger.detachAppender(appender);
        appLogger.setLevel(previousLevel);
        appender.stop();
    }

    @Test
    void 작성_답글_수정_삭제와_잠금_시간_초과의_로그에는_본문과_이름이_없고_사용자_id만_있다() throws Exception {
        giveProfile(partner, NAME, ORGANIZATION);
        String eventId = publicEventId();

        String rootId = createdId(postComment(partner, eventId, WRITE_BODY));
        createdId(postReply(partner, rootId, REPLY_BODY));
        putComment(partner, rootId, EDIT_BODY).andExpect(status().isOk());
        postCommentJson(partner, eventId, "{}").andExpect(status().isBadRequest());
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (PreparedStatement lock =
                    other.prepareStatement("SELECT id FROM users WHERE id = ?::uuid FOR UPDATE")) {
                lock.setString(1, partner.getId().toString());
                lock.execute();
            }
            postComment(partner, eventId, BUSY_BODY).andExpect(status().isServiceUnavailable());
        }
        deleteComment(partner, rootId).andExpect(status().isNoContent());

        List<String> logs = messages();
        assertThat(logs)
                .as("잠금 시간 초과 경고가 사용자 id와 함께 남는다")
                .anyMatch(log -> log.contains(partner.getId().toString()));
        for (String secret : List.of(WRITE_BODY, REPLY_BODY, EDIT_BODY, BUSY_BODY, NAME, ORGANIZATION)) {
            assertThat(logs).as("로그에 남으면 안 되는 값: " + secret).noneMatch(log -> log.contains(secret));
        }
    }

    /** 메시지와 예외 사슬의 메시지를 모두 모은다. */
    private List<String> messages() {
        List<String> messages = new ArrayList<>();
        for (ILoggingEvent event : new ArrayList<>(appender.list)) {
            messages.add(event.getFormattedMessage());
            for (IThrowableProxy proxy = event.getThrowableProxy(); proxy != null; proxy = proxy.getCause()) {
                messages.add(proxy.getClassName() + ": " + proxy.getMessage());
            }
        }
        return messages;
    }
}
