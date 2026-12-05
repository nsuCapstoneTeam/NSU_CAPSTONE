package com.nsu.capstone.music;

import com.nsu.capstone.global.alert.OperatorAlertSender;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 보낸 알림을 모으는 대역. {@code hold}가 열릴 때까지 전송 스레드를 붙잡는다. */
final class RecordingAlertSender implements OperatorAlertSender {

    private final BlockingQueue<String> sent = new LinkedBlockingQueue<>();

    volatile CountDownLatch hold = new CountDownLatch(0);

    volatile boolean delivered = true;

    volatile boolean configured = true;

    String next() throws InterruptedException {
        return sent.poll(5, TimeUnit.SECONDS);
    }

    boolean nothingMore() throws InterruptedException {
        return sent.poll(300, TimeUnit.MILLISECONDS) == null;
    }

    @Override
    public boolean enabled() {
        return configured;
    }

    @Override
    public boolean send(String text) {
        sent.add(text);
        try {
            hold.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return delivered;
    }

    @Override
    public Duration timeout() {
        return Duration.ofSeconds(1);
    }
}
