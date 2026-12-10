package com.nsu.capstone.music;

import com.nsu.capstone.global.logging.RequestIdExecutors;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;

/** AI 음원 등록을 스스로 돌리는 배경 작업. 스케줄러 스레드는 점유만 하고 처리는 작업 스레드에 맡긴다(ADR music_upload/06 §5). */
@Slf4j
class AudioRegistrationJob {

    private final boolean enabled;

    private final int maxInFlight;

    private final AudioRegistrationTable attempts;

    private final Consumer<ClaimedRevision> process;

    private final RegistrationAlerts alerts;

    private final Duration stuckAfter;

    private final int stuckBatch;

    private final ActiveNotifier notifier;

    private final AtomicInteger running = new AtomicInteger();

    private final ExecutorService workers;

    AudioRegistrationJob(
            boolean enabled,
            int maxInFlight,
            AudioRegistrationTable attempts,
            Consumer<ClaimedRevision> process,
            RegistrationAlerts alerts,
            Duration stuckAfter,
            int stuckBatch,
            ActiveNotifier notifier) {
        this.enabled = enabled;
        this.maxInFlight = maxInFlight;
        this.attempts = attempts;
        this.process = process;
        this.alerts = alerts;
        this.stuckAfter = stuckAfter;
        this.stuckBatch = stuckBatch;
        this.notifier = notifier;
        this.workers = RequestIdExecutors.wrap(new ThreadPoolExecutor(
                maxInFlight,
                maxInFlight,
                0L,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                task -> Thread.ofPlatform()
                        .daemon()
                        .name("music-ai-registration")
                        .unstarted(task),
                new ThreadPoolExecutor.AbortPolicy()));
    }

    @Scheduled(fixedDelayString = "${music.ai-registration.tick}")
    void tick() {
        if (!enabled) {
            return;
        }
        int free = freeSlots();
        if (free > 0) {
            attempts.claim(free).forEach(this::submit);
        }
        alertNewlyStuckSafely();
        sweepNotifications();
    }

    private int freeSlots() {
        return maxInFlight - running.get();
    }

    /** 등록에 쓰고 남은 자리만 통지에 쓴다(§12). */
    private void sweepNotifications() {
        int free = freeSlots();
        if (free > 0) {
            // 맡기기가 거절되면 잡아 둔 시각이 지난 뒤의 sweep이 보낸다
            notifier.claimDue(free).forEach(due -> offer(() -> notifier.send(due)));
        }
    }

    /** 점유 뒤에 돈다. 곡 ID는 알림에 넣지 않고 이 로그에만 남긴다(§14). */
    private void alertNewlyStuckSafely() {
        try {
            List<RevisionRef> stuck = attempts.markStuck(stuckAfter, stuckBatch);
            stuck.forEach(ref ->
                    log.warn("AI 음원 등록이 오래 걸리고 있다. musicId={} audioRevision={}", ref.musicId(), ref.audioRevision()));
            alerts.stuck(stuck.size());
        } catch (DataAccessException e) {
            log.warn("AI 음원 등록 지연 곡을 세지 못했다. error={}", e.getClass().getSimpleName());
        }
    }

    private void submit(ClaimedRevision claimed) {
        if (!offer(() -> process.accept(claimed))) {
            attempts.release(claimed);
        }
    }

    /** 작업 스레드가 맡지 않으면 false다. */
    private boolean offer(Runnable work) {
        running.incrementAndGet();
        try {
            workers.execute(() -> {
                try {
                    work.run();
                } finally {
                    running.decrementAndGet();
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            running.decrementAndGet();
            return false;
        }
    }

    void stop() {
        workers.shutdownNow();
    }
}
