package com.nsu.capstone.identity.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/** 한 클래스의 로거가 남긴 이벤트를 모은다. OAuth 실패 줄이 경로마다 남는지 단위 테스트에서 본다(NSU-160). */
public final class CapturedLogs implements AutoCloseable {

    private final Logger logger;
    private final Level previousLevel;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private CapturedLogs(Class<?> owner) {
        logger = (Logger) LoggerFactory.getLogger(owner);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender.start();
        logger.addAppender(appender);
    }

    public static CapturedLogs of(Class<?> owner) {
        return new CapturedLogs(owner);
    }

    /** 메시지가 prefix로 시작하는 이벤트를 "레벨 메시지" 문자열로 돌려준다. */
    public List<String> linesStartingWith(String prefix) {
        return appender.list.stream()
                .filter(event -> event.getFormattedMessage().startsWith(prefix))
                .map(event -> event.getLevel() + " " + event.getFormattedMessage())
                .toList();
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(previousLevel);
    }
}
