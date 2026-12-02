package com.nsu.capstone.verification.externalaccount.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccount;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountException;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountFailure;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/** 06 §11.1 "운영자 알림"과 ADR operator_alert/00 원칙 테스트 1·3·8. */
class ExternalAccountRefreshJobAlertIntegrationTest extends ExternalAccountServiceTestBase {

    private static final String LAST_SUCCESS_KEY = "extacct:refresh-job:last-success";
    private static final String BODY_PREFIX = "[NSU] 외부 계정 ID 확인 작업이 멈춘 것으로 보인다: ";

    @Autowired
    ExternalAccountRefreshJob job;

    private final Logger jobLogger = (Logger) LoggerFactory.getLogger(ExternalAccountRefreshJob.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void captureJobLogs() {
        logs.list = new CopyOnWriteArrayList<>(); // 알림 스레드도 로그를 남긴다
        logs.start();
        jobLogger.addAppender(logs);
    }

    @AfterEach
    void releaseJobLogs() {
        jobLogger.detachAppender(logs);
    }

    @BeforeEach
    void youtubeIsDown() {
        when(youtubeGateway.findPublicChannelIds(anyList()))
                .thenThrow(new ExternalAccountException(
                        ExternalAccountFailure.EXTERNAL_PROVIDER_UNAVAILABLE, "YouTube 장애"));
        when(alertSender.enabled()).thenReturn(true);
        when(alertSender.send(anyString())).thenReturn(true);
    }

    @Test
    void 마지막_성공이_3일을_넘으면_틀에_시각과_행_수만_넣은_알림을_한_번_보낸다() {
        account("alert-stale-success@example.com", "UCsecretchannel", daysAgo(8));
        lastSuccess(daysAgo(4));

        job.run();

        verify(alertSender, timeout(3000))
                .send(BODY_PREFIX + "마지막 성공 " + daysAgo(4) + ", 가장 오래된 refreshed_at " + daysAgo(8) + ", 대상 행 수 1");
        verify(alertSender).send(anyString());
    }

    @Test
    void 전송이_멈춰_있어도_실행은_끝나고_31일_지난_행은_지워진다() {
        ExternalAccount expired = account("alert-stalled-send@example.com", "UCexpired", daysAgo(31));
        CountDownLatch release = new CountDownLatch(1);
        when(alertSender.send(anyString())).thenAnswer(invocation -> release.await(30, TimeUnit.SECONDS));
        ExecutorService runner = Executors.newSingleThreadExecutor();
        try {
            assertThat(runner.submit(job::run)).succeedsWithin(Duration.ofSeconds(10));
            assertThat(repository.findById(expired.id())).isEmpty();
        } finally {
            release.countDown();
            runner.shutdownNow();
        }
    }

    @Test
    void 전송이_false면_WARN을_남기고_31일_지난_행은_지워지며_멈춤_ERROR는_한_줄이다() throws Exception {
        ExternalAccount expired = account("alert-send-false@example.com", "UCexpired", daysAgo(31));
        when(alertSender.send(anyString())).thenReturn(false);

        job.run();

        waitUntil(() -> alertWarnings().size() == 1);
        assertThat(repository.findById(expired.id())).isEmpty();
        assertThat(logged(Level.ERROR)).singleElement().asString().contains("멈춘 것으로 보인다");
    }

    @Test
    void 알림_실행기가_거절해도_WARN만_남기고_31일_지난_행은_지워진다() {
        CountDownLatch release = new CountDownLatch(1);
        when(alertSender.send(anyString())).thenAnswer(invocation -> release.await(30, TimeUnit.SECONDS));
        try {
            // 첫 알림은 알림 스레드를 붙잡고, 두 번째는 대기 칸을 채운다
            lastSuccess(daysAgo(4));
            job.run();
            lastSuccess(daysAgo(4));
            job.run();
            ExternalAccount expired = account("alert-rejected@example.com", "UCexpired", daysAgo(31));
            lastSuccess(daysAgo(4));

            assertThatCode(job::run).doesNotThrowAnyException();

            assertThat(repository.findById(expired.id())).isEmpty();
            assertThat(alertWarnings()).hasSize(1);
            assertThat(logged(Level.ERROR)).hasSize(3).allMatch(message -> message.contains("멈춘 것으로 보인다"));
        } finally {
            release.countDown();
            // 대기 칸에 남은 알림까지 나가야 다음 테스트의 가짜 전송기에 닿지 않는다
            verify(alertSender, timeout(3000).times(2)).send(anyString());
        }
    }

    private List<String> alertWarnings() {
        return logged(Level.WARN).stream()
                .filter(message -> message.contains("운영자 알림"))
                .toList();
    }

    private List<String> logged(Level level) {
        return logs.list.stream()
                .filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private static Instant daysAgo(int days) {
        return NOW.minusSeconds(days * 86_400L);
    }

    private void lastSuccess(Instant at) {
        redis.opsForValue().set(LAST_SUCCESS_KEY, at.toString());
    }

    private ExternalAccount account(String email, String channelId, Instant refreshedAt) {
        User artist = newUser(UserRole.ARTIST, email);
        ExternalAccount account = new ExternalAccount(
                uuidV7Generator.generate(),
                artist.getId(),
                ExternalAccountProvider.YOUTUBE,
                channelId,
                refreshedAt,
                refreshedAt);
        inTransaction(() -> repository.insert(repository.lockArtist(artist.getId()), account));
        return account;
    }
}
