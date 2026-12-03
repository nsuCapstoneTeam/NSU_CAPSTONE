package com.nsu.capstone.music;

import com.nsu.capstone.global.alert.OperatorAlertSender;
import com.nsu.capstone.global.logging.RequestIdExecutors;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** AI 음원 등록의 운영 알림(ADR music_upload/06 §14). 본문에는 고정 문장, 라벨, 건수만 넣고 보내기를 기다리지 않는다. */
@Slf4j
@RequiredArgsConstructor
class RegistrationAlerts {

    private final OperatorAlertSender sender;

    private final Duration interval;

    private final Clock clock;

    private final Window rejection = new Window("입력 거절");

    private final Window setup = new Window("설정 오류");

    private final Window failure = new Window("실패");

    private final Window delay = new Window("지연");

    private final ExecutorService executor = RequestIdExecutors.wrap(new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),
            task -> Thread.ofPlatform()
                    .daemon()
                    .name("music-ai-registration-alert")
                    .unstarted(task),
            new ThreadPoolExecutor.AbortPolicy()));

    void setupFault(AttemptResult.SetupAlert alert) {
        setup.report(label(alert));
    }

    /** {@code outcome}은 {@code FAILED} 전이의 결과다. */
    void failed(RevisionTransitions.Outcome outcome, AttemptResult.FailCause cause) {
        if (outcome == RevisionTransitions.Outcome.APPLIED) {
            failure.report(label(cause));
        }
    }

    /** {@code outcome}은 창구의 결과, {@code reason}은 AI의 reason이다. AI가 말하지 않은 reason은 "기타"다(ADR music_upload/05 §10). */
    void inputRejected(InputRejections.Outcome outcome, String reason) {
        switch (outcome) {
            case DELETED -> rejection.report(reasonLabel(reason) + "(곡 삭제)");
            case KEPT -> rejection.report(reasonLabel(reason) + "(곡 유지)");
            case NOT_APPLICABLE -> {}
        }
    }

    /** {@code newlyStuck}은 이번에 처음 센 곡 수다. */
    void stuck(int newlyStuck) {
        if (newlyStuck > 0) {
            delay.report("새로 센 곡", newlyStuck, "새로 센 곡 " + newlyStuck + "건");
        }
    }

    private void send(String text) {
        if (!sender.enabled()) {
            return;
        }
        try {
            executor.execute(() -> {
                if (!sender.send(text)) {
                    log.warn("AI 음원 등록 알림 전송을 확인하지 못했다");
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("앞선 알림이 끝나지 않았거나 서버가 내려가는 중이라 AI 음원 등록 알림을 맡기지 못했다");
        }
    }

    private static String label(AttemptResult.SetupAlert alert) {
        return switch (alert) {
            case BAD_REQUEST -> "요청 형식 400";
            case AUTH -> "인증 401·403";
            case TOO_LARGE -> "크기 413";
            case UNSUPPORTED_MEDIA -> "형식 415";
            case SHA_MISMATCH -> "SHA 불일치";
            case CONTRACT -> "계약 위반";
            case UNKNOWN_RESPONSE -> "모르는 응답";
            case AI_INTERNAL -> "AI 내부 오류";
            case SOURCE_READ -> "원본 읽기";
            case NOTIFY_REJECTED -> "통지 거절";
        };
    }

    private static String label(AttemptResult.FailCause cause) {
        return switch (cause) {
            case SOURCE_CONFLICT -> "원본 충돌";
            case AI_DELETED -> "AI에서 삭제됨";
            case FAILED_FINAL -> "처리 실패(재시도 불가)";
            case SOURCE_INTEGRITY -> "원본 무결성";
        };
    }

    private static String reasonLabel(String reason) {
        return switch (reason) {
            case "unsupported_format" -> "지원하지 않는 형식";
            case "audio_decode_failed" -> "해석 실패";
            case "audio_duration_below_minimum" -> "길이 미달";
            case "audio_duration_above_maximum" -> "길이 초과";
            case "audio_file_empty" -> "빈 파일";
            default -> "기타";
        };
    }

    void stop() {
        executor.shutdownNow();
    }

    /** 알림 종류 하나. 간격에 한 건만 보내고 그 사이의 사건은 라벨별로 센다. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    private final class Window {

        private final String title;

        private final Map<String, Integer> unsent = new LinkedHashMap<>();

        private Instant lastSent;

        private void report(String label) {
            report(label, 1, label);
        }

        private synchronized void report(String label, int events, String headline) {
            Instant now = clock.instant();
            if (lastSent != null && now.isBefore(lastSent.plus(interval))) {
                unsent.merge(label, events, Integer::sum);
                return;
            }
            lastSent = now;
            send("[NSU] AI 음원 등록 " + title + ": " + headline + takeUnsent());
        }

        private String takeUnsent() {
            if (unsent.isEmpty()) {
                return "";
            }
            int total = unsent.values().stream().mapToInt(Integer::intValue).sum();
            String byLabel = unsent.entrySet().stream()
                    .map(counted -> counted.getKey() + " " + counted.getValue() + "건")
                    .collect(Collectors.joining(", "));
            unsent.clear();
            return ". 앞 알림 뒤 보내지 않은 " + total + "건(" + byLabel + ")";
        }
    }
}
