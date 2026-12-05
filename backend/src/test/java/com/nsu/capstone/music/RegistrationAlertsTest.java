package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** AI 음원 등록 운영 알림(ADR music_upload/06 §14) */
@ExtendWith(OutputCaptureExtension.class)
class RegistrationAlertsTest {

    private final RecordingAlertSender sender = new RecordingAlertSender();

    private final MovableClock clock = new MovableClock();

    private final RegistrationAlerts alerts = new RegistrationAlerts(sender, Duration.ofMinutes(10), clock);

    @AfterEach
    void stopAlerts() {
        alerts.stop();
    }

    @Test
    void 설정_오류는_라벨을_넣어_알린다() throws InterruptedException {
        alerts.setupFault(AttemptResult.SetupAlert.AUTH);

        assertThat(sender.next()).isEqualTo("[NSU] AI 음원 등록 설정 오류: 인증 401·403");
    }

    @Test
    void 같은_종류는_간격에_한_건이고_사이의_건수를_라벨별로_다음_알림에_넣는다() throws InterruptedException {
        alerts.setupFault(AttemptResult.SetupAlert.AUTH);
        sender.next();

        alerts.setupFault(AttemptResult.SetupAlert.AUTH);
        alerts.setupFault(AttemptResult.SetupAlert.TOO_LARGE);
        clock.advance(Duration.ofMinutes(9));
        alerts.setupFault(AttemptResult.SetupAlert.AUTH);
        assertThat(sender.nothingMore()).isTrue();
        clock.advance(Duration.ofMinutes(1));
        alerts.setupFault(AttemptResult.SetupAlert.SOURCE_READ);

        assertThat(sender.next()).isEqualTo("[NSU] AI 음원 등록 설정 오류: 원본 읽기. 앞 알림 뒤 보내지 않은 3건(인증 401·403 2건, 크기 413 1건)");
    }

    @Test
    void 등록_실패는_FAILED가_적용됐을_때만_다른_종류와_따로_알린다() throws InterruptedException {
        alerts.setupFault(AttemptResult.SetupAlert.AUTH);
        sender.next();

        alerts.failed(RevisionTransitions.Outcome.NOT_APPLICABLE, AttemptResult.FailCause.SOURCE_CONFLICT);
        alerts.failed(RevisionTransitions.Outcome.LEASE_LOST, AttemptResult.FailCause.AI_DELETED);
        assertThat(sender.nothingMore()).isTrue();
        alerts.failed(RevisionTransitions.Outcome.APPLIED, AttemptResult.FailCause.SOURCE_INTEGRITY);

        assertThat(sender.next()).isEqualTo("[NSU] AI 음원 등록 실패: 원본 무결성");
    }

    @Test
    void 입력_거절은_사유_라벨과_곡_처리를_알리고_창구가_적용하지_않았으면_알리지_않는다() throws InterruptedException {
        alerts.inputRejected(InputRejections.Outcome.NOT_APPLICABLE, "audio_decode_failed");
        assertThat(sender.nothingMore()).isTrue();

        alerts.inputRejected(InputRejections.Outcome.DELETED, "audio_decode_failed");

        assertThat(sender.next()).isEqualTo("[NSU] AI 음원 등록 입력 거절: 해석 실패(곡 삭제)");

        clock.advance(Duration.ofMinutes(10));
        alerts.inputRejected(InputRejections.Outcome.KEPT, "SomethingNew");

        assertThat(sender.next()).isEqualTo("[NSU] AI 음원 등록 입력 거절: 기타(곡 유지)");
    }

    @Test
    void 알림_스레드에_맡기지_못해도_예외_없이_경고만_남긴다(CapturedOutput output) throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        sender.hold = release;
        alerts.setupFault(AttemptResult.SetupAlert.AUTH);
        sender.next();
        alerts.failed(RevisionTransitions.Outcome.APPLIED, AttemptResult.FailCause.SOURCE_CONFLICT);

        alerts.inputRejected(InputRejections.Outcome.DELETED, "audio_file_empty");

        assertThat(output).contains("AI 음원 등록 알림을 맡기지 못했다");
        release.countDown();
    }

    @Test
    void 알림_전송을_확인하지_못하면_경고를_남긴다(CapturedOutput output) throws InterruptedException {
        sender.delivered = false;

        alerts.setupFault(AttemptResult.SetupAlert.AUTH);
        sender.next();

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(output).contains("AI 음원 등록 알림 전송을 확인하지 못했다"));
    }

    @Test
    void 보낼_곳이_없으면_보내지_않는다() throws InterruptedException {
        sender.configured = false;

        alerts.setupFault(AttemptResult.SetupAlert.AUTH);

        assertThat(sender.nothingMore()).isTrue();
    }

    @Test
    void 등록_지연은_새로_센_곡_수를_알리고_간격_사이의_수를_넘긴다() throws InterruptedException {
        alerts.stuck(0);
        assertThat(sender.nothingMore()).isTrue();

        alerts.stuck(2);

        assertThat(sender.next()).isEqualTo("[NSU] AI 음원 등록 지연: 새로 센 곡 2건");

        alerts.stuck(3);
        alerts.stuck(1);
        clock.advance(Duration.ofMinutes(10));
        alerts.stuck(1);

        assertThat(sender.next()).isEqualTo("[NSU] AI 음원 등록 지연: 새로 센 곡 1건. 앞 알림 뒤 보내지 않은 4건(새로 센 곡 4건)");
    }

    private static final class MovableClock extends Clock {

        private volatile Instant now = Instant.parse("2026-12-03T00:00:00Z");

        private void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
