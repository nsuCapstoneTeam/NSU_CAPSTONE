package com.nsu.capstone.music;

import com.nsu.capstone.global.logging.RequestIdExecutors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** AI 음원 등록을 스스로 돌리는 배경 작업. 스케줄러 스레드는 점유만 하고 처리는 작업 스레드에 맡긴다(ADR music_upload/06 §5). */
class AudioRegistrationJob {

    private final boolean enabled;

    private final int maxInFlight;

    private final AudioRegistrationTable attempts;

    private final Consumer<ClaimedRevision> process;

    private final AtomicInteger running = new AtomicInteger();

    private final ExecutorService workers;

    AudioRegistrationJob(
            boolean enabled, int maxInFlight, AudioRegistrationTable attempts, Consumer<ClaimedRevision> process) {
        this.enabled = enabled;
        this.maxInFlight = maxInFlight;
        this.attempts = attempts;
        this.process = process;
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

    void tick() {
        if (!enabled) {
            return;
        }
        int free = maxInFlight - running.get();
        if (free > 0) {
            attempts.claim(free).forEach(this::submit);
        }
    }

    private void submit(ClaimedRevision claimed) {
        running.incrementAndGet();
        try {
            workers.execute(() -> {
                try {
                    process.accept(claimed);
                } finally {
                    running.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            running.decrementAndGet();
            attempts.release(claimed);
        }
    }

    void stop() {
        workers.shutdownNow();
    }
}
