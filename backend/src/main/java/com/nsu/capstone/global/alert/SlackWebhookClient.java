package com.nsu.capstone.global.alert;

import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class SlackWebhookClient implements OperatorAlertSender, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SlackWebhookClient.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient client;
    private final URI endpoint;
    private final Duration timeout;

    @Autowired
    SlackWebhookClient(OperatorAlertProperties properties) {
        this(
                HttpClient.newBuilder().connectTimeout(properties.timeout()).build(),
                properties.slackWebhookUrl().isEmpty() ? null : URI.create(properties.slackWebhookUrl()),
                properties.timeout());
        if (!enabled()) log.warn("운영자 알림 Slack Webhook이 없어 외부 알림을 보내지 않습니다.");
    }

    SlackWebhookClient(HttpClient client, URI endpoint, Duration timeout) {
        this.client = client;
        this.endpoint = endpoint;
        this.timeout = timeout;
    }

    @Override
    public boolean enabled() {
        return endpoint != null;
    }

    @Override
    public boolean send(String text) {
        if (!enabled()) return false;
        Future<HttpResponse<String>> pending;
        try {
            String body = JSON.writeValueAsString(Map.of("text", escapeSlackControlCharacters(text)));
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception exception) {
            return false;
        }
        try {
            HttpResponse<String> response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return response.statusCode() == 200 && "ok".equals(response.body().strip());
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception exception) {
            pending.cancel(true);
            return false;
        }
    }

    @Override
    public Duration timeout() {
        return timeout;
    }

    /** Slack은 평문의 <, >를 멘션·링크 문법으로, &를 entity의 시작으로 읽는다. &를 먼저 바꿔야 두 번 escape하지 않는다. */
    private static String escapeSlackControlCharacters(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Override
    @PreDestroy
    public void close() {
        client.shutdownNow();
    }
}
