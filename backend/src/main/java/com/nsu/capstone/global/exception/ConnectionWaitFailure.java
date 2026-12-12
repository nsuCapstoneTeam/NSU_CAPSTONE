package com.nsu.capstone.global.exception;

import java.sql.SQLTransientConnectionException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.StringJoiner;
import lombok.extern.slf4j.Slf4j;

/** DB 연결 대기 실패(풀에서 연결 대기 상한 안에 연결을 받지 못함)의 판별, 로그, 다시 보낼 때까지의 초 */
@Slf4j
public final class ConnectionWaitFailure {

    // shortcut: 측정 없이 연결 대기 상한과 같게 둔 값, NSU-175 풀 지표를 본 뒤 다시 본다
    public static final long RETRY_AFTER_SECONDS = 1;

    private ConnectionWaitFailure() {}

    /** 원인 사슬에 SQLTransientConnectionException이 있으면 참. null이면 거짓. 사슬이 순환해도 끝난다 */
    public static boolean isCauseOf(Throwable failure) {
        return waitFailureIn(failure) != null;
    }

    /**
     * isCauseOf가 참인 예외를 넘긴다. 사슬의 SQLTransientConnectionException에 원인이 없으면 WARN 한 줄(클래스 이름 사슬), 원인이 있거나 사슬에 없으면
     * ERROR와 스택
     */
    public static void log(Throwable failure) {
        SQLTransientConnectionException waitFailure = waitFailureIn(failure);
        if (waitFailure != null && waitFailure.getCause() == null) {
            log.warn("DB 연결 대기 상한을 넘겨 503으로 응답했다: {}", classNameChain(failure));
            return;
        }
        log.error("DB 연결 대기 상한을 넘겼고 풀에 최근 연결 오류가 기록돼 있어 503으로 응답했다", failure);
    }

    private static SQLTransientConnectionException waitFailureIn(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof SQLTransientConnectionException waitFailure) {
                return waitFailure;
            }
        }
        return null;
    }

    private static String classNameChain(Throwable failure) {
        StringJoiner names = new StringJoiner(" > ");
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            names.add(cause.getClass().getSimpleName());
        }
        return names.toString();
    }
}
