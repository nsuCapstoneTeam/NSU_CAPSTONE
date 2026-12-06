package com.nsu.capstone.music;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** AI 음원 등록 설정({@code config/music-ai-registration.properties}, ADR music_upload/06 §15) */
@ConfigurationProperties("music.ai-registration")
record AiRegistrationProperties(
        boolean enabled,
        String baseUrl,
        int maxInFlight,
        Duration tick,
        Duration lease,
        Duration deadlineMargin,
        Duration aiBusyHold,
        NotifyActive notifyActive,
        Http register,
        Http status,
        ProcessingPoll processingPoll,
        Duration resendWait,
        Backoff backoff,
        Duration sourceReadTimeout,
        Duration stuckAlertAfter,
        int stuckBatch,
        Duration alertInterval) {

    private static final String PREFIX = "music.ai-registration.";

    /** DB 문장 상한({@code config/database.properties}의 {@code statement_timeout}, NSU-155) */
    static final Duration STATEMENT_LIMIT = Duration.ofSeconds(10);

    /** 한 시도의 최악 시간에 더하는 DB, 창구, 여유의 몫(§5) */
    private static final Duration ATTEMPT_SLACK = Duration.ofSeconds(30);

    /** 오류에는 속성 이름만 담는다. */
    AiRegistrationProperties {
        requirePositive(tick, "tick");
        requirePositive(lease, "lease");
        requirePositive(deadlineMargin, "deadline-margin");
        requirePositive(aiBusyHold, "ai-busy-hold");
        requirePositive(register.connectTimeout(), "register.connect-timeout");
        requirePositive(register.readTimeout(), "register.read-timeout");
        requirePositive(status.connectTimeout(), "status.connect-timeout");
        requirePositive(status.readTimeout(), "status.read-timeout");
        requirePositive(processingPoll.interval(), "processing-poll.interval");
        requirePositive(resendWait, "resend-wait");
        requirePositive(backoff.base(), "backoff.base");
        requirePositive(backoff.max(), "backoff.max");
        requirePositive(sourceReadTimeout, "source-read-timeout");
        requirePositive(stuckAlertAfter, "stuck-alert-after");
        requirePositive(alertInterval, "alert-interval");
        requireAtLeastOne(maxInFlight, "max-in-flight");
        requireAtLeastOne(processingPoll.max(), "processing-poll.max");
        requireAtLeastOne(stuckBatch, "stuck-batch");
        if (backoff.base().compareTo(backoff.max()) > 0) {
            throw new IllegalStateException(PREFIX + "backoff.base는 " + PREFIX + "backoff.max 이하여야 한다");
        }
        // 꺼져 있으면 주소가 비어도 된다
        if (enabled) {
            requireBaseUrl(baseUrl);
        }
    }

    /** 호출마다 남아 있어야 하는 점유 시간. 창구 호출의 상한은 {@code writeWait}다(§5·§6). */
    RegistrationSendGate.Budgets budgets(Duration writeWait) {
        return new RegistrationSendGate.Budgets(
                status.total().plus(deadlineMargin),
                register.total().plus(deadlineMargin),
                writeWait.plus(deadlineMargin),
                aiBusyHold);
    }

    /** 보통의 시도가 한 점유 안에 끝나고, 새 점유가 첫 GET, 원본 읽기, 첫 PUT을 할 수 있어야 한다(§5). */
    void requireLeaseCovers(Duration writeWait) {
        Duration retryWait = AttemptPolicy.MAX_RETRY_AFTER_IN_ATTEMPT;
        Duration worstAttempt = sourceReadTimeout
                .plus(status.total().multipliedBy(2))
                .plus(register.total().multipliedBy(2))
                .plus(resendWait.compareTo(retryWait) > 0 ? resendWait : retryWait)
                .plus(processingPoll.interval().plus(status.total()).multipliedBy(processingPoll.max()))
                .plus(writeWait)
                .plus(ATTEMPT_SLACK);
        RegistrationSendGate.Budgets calls = budgets(writeWait);
        Duration firstCalls = sourceReadTimeout.plus(calls.status()).plus(calls.register());
        if (lease.compareTo(worstAttempt) <= 0 || lease.compareTo(firstCalls) <= 0) {
            throw new IllegalStateException(PREFIX + "lease는 한 시도의 최악 시간 합(ADR music_upload/06 §5)보다 길어야 한다");
        }
    }

    /** 켤 때만 지키는 조건. 원본을 읽을 저장소가 있고, 작업이 업로드의 쓰기 허가와 DB 연결을 다 쓰지 않아야 한다(§5·§11). */
    void requireRunnable(boolean storageEnabled, int writePermits, int maximumPoolSize) {
        if (!storageEnabled) {
            throw new IllegalStateException(PREFIX + "enabled=true면 music.storage.enabled=true여야 한다");
        }
        // 더 빌리는 연결은 작업 스레드마다 하나와 스케줄러 하나다
        if (writePermits + maxInFlight + 1 >= maximumPoolSize) {
            throw new IllegalStateException(
                    "music.write-permits와 " + PREFIX + "max-in-flight에 1을 더한 값은 DB 최대 연결 수보다 작아야 한다");
        }
        if (maxInFlight >= writePermits) {
            throw new IllegalStateException(PREFIX + "max-in-flight는 music.write-permits보다 작아야 한다");
        }
    }

    /** 호출 직전에 남긴 여유가 연결 대기와 전이, 창구 문장보다 짧으면 호출이 점유가 끝난 뒤까지 이어질 수 있다(§5). */
    void requireDeadlineMarginCovers(Duration connectionTimeout) {
        if (deadlineMargin.compareTo(connectionTimeout.plus(STATEMENT_LIMIT)) <= 0) {
            throw new IllegalStateException(
                    PREFIX + "deadline-margin은 spring.datasource.hikari.connection-timeout과 DB 문장 상한의 합보다 길어야 한다");
        }
    }

    // shortcut: PR #321 AiSearchProperties와 같은 규칙의 복사다, 두 PR 머지 뒤 global로 뺄지 본다
    /** 경로를 붙여 부르므로 scheme, host, port만 받는다. URI는 범위 밖 포트도 읽으므로 직접 거절한다. */
    private static void requireBaseUrl(String baseUrl) {
        URI uri = parse(baseUrl);
        boolean webScheme =
                uri != null && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        if (!webScheme
                || uri.getHost() == null
                || uri.getPort() == 0
                || uri.getPort() > 65535
                || uri.getRawUserInfo() != null
                || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalStateException(PREFIX + "base-url은 경로와 쿼리가 없는 http 또는 https 주소여야 하고, 포트는 1~65535다");
        }
    }

    private static URI parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return new URI(value);
        } catch (URISyntaxException invalid) {
            // 예외에 주소 값이 들어 있어 원인으로 잇지 않는다
            return null;
        }
    }

    private static void requirePositive(Duration value, String property) {
        if (value == null || !value.isPositive()) {
            throw new IllegalStateException(PREFIX + property + "은 0보다 커야 한다");
        }
    }

    private static void requireAtLeastOne(int value, String property) {
        if (value < 1) {
            throw new IllegalStateException(PREFIX + property + "은 1 이상이어야 한다");
        }
    }

    record NotifyActive(boolean enabled) {}

    record Http(Duration connectTimeout, Duration readTimeout) {

        private Duration total() {
            return connectTimeout.plus(readTimeout);
        }
    }

    record ProcessingPoll(Duration interval, int max) {}

    record Backoff(Duration base, Duration max) {}
}
