package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 한 시도의 예산과 분기(ADR music_upload/06 §7·§8) */
class AttemptPolicyTest {

    private static final Sha256 PROFILE = new Sha256("a".repeat(64));

    private static final Duration RESEND_WAIT = Duration.ofSeconds(5);

    private static final Duration INTERVAL = Duration.ofSeconds(7);

    private final AttemptPolicy policy = new AttemptPolicy(RESEND_WAIT, INTERVAL, 2);

    @Test
    void profile을_모르면_PUT부터_하고_ready면_그_응답의_profile로_ACTIVE다() {
        AttemptPolicy.Step first = policy.start(Optional.empty(), Optional.empty());
        assertThat(first.action()).isEqualTo(new AttemptPolicy.Put(Duration.ZERO));

        AttemptPolicy.Step done = policy.onRegister(first.state(), new RegisterObservation.Ready(Optional.of(PROFILE)));

        assertThat(done.action()).isEqualTo(new AttemptPolicy.Finish(new AttemptResult.Activate(Optional.of(PROFILE))));
    }

    @Test
    void profile을_알면_그_profile로_상태_GET부터_하고_PUT을_세지_않는다() {
        AttemptPolicy.Step first = policy.start(Optional.of(PROFILE), Optional.empty());

        assertThat(first.action()).isEqualTo(new AttemptPolicy.GetStatus(AttemptPolicy.Purpose.INITIAL, Duration.ZERO));
        assertThat(first.state()).isEqualTo(new AttemptPolicy.State(0, true, false, 0, Optional.of(PROFILE)));
    }

    @Test
    void 기록된_판정이_있으면_HTTP_없이_그_판정으로_끝낸다() {
        AttemptPolicy.Step rejected = policy.start(
                Optional.of(PROFILE),
                Optional.of(new AttemptPolicy.AiVerdict(
                        AttemptPolicy.AiVerdict.Kind.INPUT_REJECTED, Optional.of("too_short"))));
        AttemptPolicy.Step conflicted = policy.start(
                Optional.empty(),
                Optional.of(
                        new AttemptPolicy.AiVerdict(AttemptPolicy.AiVerdict.Kind.SOURCE_CONFLICT, Optional.empty())));

        assertThat(rejected.action())
                .isEqualTo(new AttemptPolicy.Finish(
                        new AttemptResult.RejectInput(new AiErrorFacts(0, "UNKNOWN", "too_short", "UNKNOWN"))));
        assertThat(conflicted.action())
                .isEqualTo(new AttemptPolicy.Finish(new AttemptResult.Fail(AttemptResult.FailCause.SOURCE_CONFLICT)));
        assertThat(rejected.state().putsSent()).isZero();
        assertThat(rejected.state().initialGetSent()).isFalse();
    }

    @Test
    void profile을_모르는_PUT_timeout은_resend_wait_뒤_같은_PUT을_한_번만_더_보낸다() {
        AttemptPolicy.Step first = policy.start(Optional.empty(), Optional.empty());

        AttemptPolicy.Step again = policy.onRegister(first.state(), new RegisterObservation.TimedOut());
        AttemptPolicy.Step done = policy.onRegister(again.state(), new RegisterObservation.TimedOut());

        assertThat(again.action()).isEqualTo(new AttemptPolicy.Put(RESEND_WAIT));
        assertThat(done.action()).isEqualTo(deferred(Duration.ZERO, null));
    }

    private static AttemptPolicy.Finish deferred(Duration retryAfter, AttemptResult.SetupAlert alert) {
        return new AttemptPolicy.Finish(
                new AttemptResult.Defer(AttemptResult.DeferKind.BACKOFF, retryAfter, Optional.ofNullable(alert)));
    }

    @Test
    void profile을_아는_PUT_timeout은_상태_GET을_먼저_하고_그_GET은_시도마다_한_번이다() {
        // 첫 GET 404 → PUT → timeout
        AttemptPolicy.Step put = new AttemptPolicy.Step(
                new AttemptPolicy.State(1, true, false, 0, Optional.of(PROFILE)), new AttemptPolicy.Put(Duration.ZERO));

        AttemptPolicy.Step check = policy.onRegister(put.state(), new RegisterObservation.TimedOut());
        AttemptPolicy.Step afterSecond = policy.onRegister(
                new AttemptPolicy.State(2, true, true, 0, Optional.of(PROFILE)), new RegisterObservation.TimedOut());

        assertThat(check.action())
                .isEqualTo(new AttemptPolicy.GetStatus(AttemptPolicy.Purpose.RECOVERY, Duration.ZERO));
        assertThat(check.state().recoveryGetSent()).isTrue();
        assertThat(afterSecond.action()).isEqualTo(deferred(Duration.ZERO, null));
    }

    @Test
    void 닿지_않은_PUT은_profile을_알아도_resend_wait_뒤_한_번_더_보내고_그_뒤에는_연기한다() {
        AttemptPolicy.State sent = new AttemptPolicy.State(1, true, false, 0, Optional.of(PROFILE));

        AttemptPolicy.Step again = policy.onRegister(sent, new RegisterObservation.Unreachable());
        AttemptPolicy.Step done = policy.onRegister(again.state(), new RegisterObservation.Unreachable());

        assertThat(again.action()).isEqualTo(new AttemptPolicy.Put(RESEND_WAIT));
        assertThat(done.action()).isEqualTo(deferred(Duration.ZERO, null));
    }

    @Test
    void 다시_보낼_수_있는_429와_5xx는_Retry_After가_30초_이하일_때만_기다렸다가_보낸다() {
        AttemptPolicy.State sent = new AttemptPolicy.State(1, false, false, 0, Optional.empty());

        assertThat(policy.onRegister(sent, busy(RegisterObservation.Resend.SEND_AGAIN, 0))
                        .action())
                .isEqualTo(new AttemptPolicy.Put(RESEND_WAIT));
        assertThat(policy.onRegister(sent, busy(RegisterObservation.Resend.SEND_AGAIN, 30))
                        .action())
                .isEqualTo(new AttemptPolicy.Put(Duration.ofSeconds(30)));
        assertThat(policy.onRegister(sent, busy(RegisterObservation.Resend.SEND_AGAIN, 31))
                        .action())
                .isEqualTo(deferred(Duration.ofSeconds(31), null));
        AttemptPolicy.State spent = new AttemptPolicy.State(2, false, false, 0, Optional.empty());
        assertThat(policy.onRegister(spent, busy(RegisterObservation.Resend.SEND_AGAIN, 10))
                        .action())
                .isEqualTo(deferred(Duration.ofSeconds(10), null));
    }

    private static RegisterObservation busy(RegisterObservation.Resend resend, long retryAfterSeconds) {
        return new RegisterObservation.Busy(resend, Duration.ofSeconds(retryAfterSeconds));
    }

    @Test
    void 다시_보낼_수_있는_503은_profile을_알면_기다린_뒤_상태를_먼저_본다() {
        AttemptPolicy.State known = new AttemptPolicy.State(1, true, false, 0, Optional.of(PROFILE));
        AttemptPolicy.State unknown = new AttemptPolicy.State(1, false, false, 0, Optional.empty());
        AttemptPolicy.State spent = new AttemptPolicy.State(2, true, false, 0, Optional.of(PROFILE));

        assertThat(policy.onRegister(known, busy(RegisterObservation.Resend.CHECK_FIRST, 20))
                        .action())
                .isEqualTo(new AttemptPolicy.GetStatus(AttemptPolicy.Purpose.RECOVERY, Duration.ofSeconds(20)));
        assertThat(policy.onRegister(unknown, busy(RegisterObservation.Resend.CHECK_FIRST, 20))
                        .action())
                .isEqualTo(new AttemptPolicy.Put(Duration.ofSeconds(20)));
        assertThat(policy.onRegister(known, busy(RegisterObservation.Resend.CHECK_FIRST, 31))
                        .action())
                .isEqualTo(deferred(Duration.ofSeconds(31), null));
        assertThat(policy.onRegister(spent, busy(RegisterObservation.Resend.CHECK_FIRST, 0))
                        .action())
                .isEqualTo(deferred(Duration.ZERO, null));
    }

    @Test
    void 다시_보내지_않는_PUT_실패는_연기하고_설정_오류면_알림_라벨을_싣는다() {
        AttemptPolicy.State sent = new AttemptPolicy.State(1, false, false, 0, Optional.empty());

        assertThat(policy.onRegister(sent, busy(RegisterObservation.Resend.LATER, 120))
                        .action())
                .isEqualTo(deferred(Duration.ofSeconds(120), null));
        assertThat(policy.onRegister(sent, new RegisterObservation.ServerFault(AttemptResult.SetupAlert.AI_INTERNAL))
                        .action())
                .isEqualTo(deferred(Duration.ZERO, AttemptResult.SetupAlert.AI_INTERNAL));
        assertThat(policy.onRegister(sent, new RegisterObservation.SetupFault(AttemptResult.SetupAlert.AUTH))
                        .action())
                .isEqualTo(deferred(Duration.ZERO, AttemptResult.SetupAlert.AUTH));
    }

    @Test
    void 입력_거절은_창구로_보내고_revision_거절은_FAILED로_끝낸다() {
        AttemptPolicy.State sent = new AttemptPolicy.State(1, false, false, 0, Optional.empty());
        AiErrorFacts facts = new AiErrorFacts(422, "INVALID_AUDIO_INPUT", "too_short", "req-1");

        assertThat(policy.onRegister(sent, new RegisterObservation.InputRejected(facts))
                        .action())
                .isEqualTo(new AttemptPolicy.Finish(new AttemptResult.RejectInput(facts)));
        assertThat(policy.onRegister(sent, new RegisterObservation.Refused(AttemptResult.FailCause.AI_DELETED))
                        .action())
                .isEqualTo(new AttemptPolicy.Finish(new AttemptResult.Fail(AttemptResult.FailCause.AI_DELETED)));
    }

    @Test
    void PUT_409_처리_중은_본문_profile로_폴링하고_본문에_없거나_폴링을_다_썼으면_연기한다() {
        Sha256 stored = new Sha256("b".repeat(64));
        AttemptPolicy.State sent = new AttemptPolicy.State(1, false, false, 0, Optional.of(stored));

        AttemptPolicy.Step polling = policy.onRegister(sent, new RegisterObservation.Processing(Optional.of(PROFILE)));

        assertThat(polling.action()).isEqualTo(new AttemptPolicy.GetStatus(AttemptPolicy.Purpose.POLL, INTERVAL));
        assertThat(polling.state()).isEqualTo(new AttemptPolicy.State(1, false, false, 1, Optional.of(PROFILE)));
        assertThat(policy.onRegister(sent, new RegisterObservation.Processing(Optional.empty()))
                        .action())
                .isEqualTo(deferred(Duration.ZERO, null));
        AttemptPolicy.State polled = new AttemptPolicy.State(2, false, false, 2, Optional.of(PROFILE));
        AttemptPolicy.Step stale = policy.onRegister(polled, new RegisterObservation.Processing(Optional.of(PROFILE)));
        assertThat(stale.action()).isEqualTo(deferred(Duration.ZERO, null));
        // 연기할 때도 받은 profile을 남긴다
        assertThat(policy.onRegister(
                                new AttemptPolicy.State(2, false, false, 2, Optional.empty()),
                                new RegisterObservation.Processing(Optional.of(PROFILE)))
                        .state()
                        .profile())
                .contains(PROFILE);
    }

    private static final Sha256 SOURCE = new Sha256("c".repeat(64));

    @Test
    void 상태_GET이_404면_PUT_예산이_남았을_때만_PUT한다() {
        AttemptPolicy.State asked = new AttemptPolicy.State(0, true, false, 0, Optional.of(PROFILE));
        AttemptPolicy.State spent = new AttemptPolicy.State(2, true, true, 0, Optional.of(PROFILE));

        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.NotRegistered())
                        .action())
                .isEqualTo(new AttemptPolicy.Put(Duration.ZERO));
        assertThat(policy.onStatus(spent, SOURCE, new StatusObservation.NotRegistered())
                        .action())
                .isEqualTo(deferred(Duration.ZERO, null));
    }

    @Test
    void 처리_중이면_폴링_예산만큼_조회한_뒤_stale_인수용_PUT을_한_번_보낸다() {
        AttemptPolicy once = new AttemptPolicy(RESEND_WAIT, INTERVAL, 1);
        AttemptPolicy.State put = once.onStatus(
                        once.start(Optional.of(PROFILE), Optional.empty()).state(),
                        SOURCE,
                        new StatusObservation.NotRegistered())
                .state();

        AttemptPolicy.Step poll = once.onRegister(put, new RegisterObservation.Processing(Optional.of(PROFILE)));
        AttemptPolicy.Step stale = once.onStatus(poll.state(), SOURCE, new StatusObservation.Processing());
        AttemptPolicy.Step done =
                once.onRegister(stale.state(), new RegisterObservation.Processing(Optional.of(PROFILE)));

        assertThat(poll.action()).isEqualTo(new AttemptPolicy.GetStatus(AttemptPolicy.Purpose.POLL, INTERVAL));
        assertThat(stale.action()).isEqualTo(new AttemptPolicy.Put(Duration.ZERO));
        assertThat(done.action()).isEqualTo(deferred(Duration.ZERO, null));
    }

    @Test
    void 복구_GET의_처리_중은_폴링_예산을_쓰지_않고_첫_폴링으로_이어진다() {
        AttemptPolicy once = new AttemptPolicy(RESEND_WAIT, INTERVAL, 1);
        AttemptPolicy.State put = once.onStatus(
                        once.start(Optional.of(PROFILE), Optional.empty()).state(),
                        SOURCE,
                        new StatusObservation.NotRegistered())
                .state();

        AttemptPolicy.Step recovery = once.onRegister(put, new RegisterObservation.TimedOut());
        AttemptPolicy.Step poll = once.onStatus(recovery.state(), SOURCE, new StatusObservation.Processing());

        assertThat(recovery.action())
                .isEqualTo(new AttemptPolicy.GetStatus(AttemptPolicy.Purpose.RECOVERY, Duration.ZERO));
        assertThat(poll.action()).isEqualTo(new AttemptPolicy.GetStatus(AttemptPolicy.Purpose.POLL, INTERVAL));
    }

    @Test
    void 상태_GET_ready는_원본_SHA가_같을_때만_조회한_profile로_ACTIVE이고_아니면_PUT이_판정한다() {
        AttemptPolicy.State asked = new AttemptPolicy.State(0, true, false, 0, Optional.of(PROFILE));

        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.Ready(Optional.of(SOURCE)))
                        .action())
                .isEqualTo(new AttemptPolicy.Finish(new AttemptResult.Activate(Optional.of(PROFILE))));
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.Ready(Optional.of(PROFILE)))
                        .action())
                .isEqualTo(new AttemptPolicy.Put(Duration.ZERO));
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.Ready(Optional.empty()))
                        .action())
                .isEqualTo(new AttemptPolicy.Put(Duration.ZERO));
    }

    @Test
    void 상태_GET_failed는_종류와_원본_SHA에_따라_창구_FAILED_PUT으로_갈린다() {
        AttemptPolicy.State asked = new AttemptPolicy.State(0, true, false, 0, Optional.of(PROFILE));
        AiErrorFacts facts = new AiErrorFacts(200, "UNKNOWN", "silent", "UNKNOWN");
        AttemptPolicy.Action put = new AttemptPolicy.Put(Duration.ZERO);

        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.InputRejected(Optional.of(SOURCE), facts))
                        .action())
                .isEqualTo(new AttemptPolicy.Finish(new AttemptResult.RejectInput(facts)));
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.InputRejected(Optional.of(PROFILE), facts))
                        .action())
                .isEqualTo(put);
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.FailedFinal(Optional.of(SOURCE)))
                        .action())
                .isEqualTo(new AttemptPolicy.Finish(new AttemptResult.Fail(AttemptResult.FailCause.FAILED_FINAL)));
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.FailedFinal(Optional.empty()))
                        .action())
                .isEqualTo(put);
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.FailedRetryable())
                        .action())
                .isEqualTo(put);
    }

    @Test
    void 상태_GET_deleted는_PUT_없이_FAILED이고_조회_실패는_PUT_없이_연기한다() {
        AttemptPolicy.State asked = new AttemptPolicy.State(0, true, false, 0, Optional.of(PROFILE));

        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.Tombstoned())
                        .action())
                .isEqualTo(new AttemptPolicy.Finish(new AttemptResult.Fail(AttemptResult.FailCause.AI_DELETED)));
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.SetupFault(AttemptResult.SetupAlert.AUTH))
                        .action())
                .isEqualTo(deferred(Duration.ZERO, AttemptResult.SetupAlert.AUTH));
        assertThat(policy.onStatus(asked, SOURCE, new StatusObservation.Unknown())
                        .action())
                .isEqualTo(deferred(Duration.ZERO, null));
    }
}
