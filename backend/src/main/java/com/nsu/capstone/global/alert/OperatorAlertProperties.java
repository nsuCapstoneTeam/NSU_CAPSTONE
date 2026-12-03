package com.nsu.capstone.global.alert;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("operator-alert")
record OperatorAlertProperties(
        @DefaultValue("") String slackWebhookUrl,
        @DefaultValue("3s") Duration timeout) {
    OperatorAlertProperties {
        if (timeout == null || timeout.toMillis() <= 0) {
            throw new IllegalArgumentException("운영자 알림 timeout은 1ms 이상이어야 합니다");
        }
        slackWebhookUrl = slackWebhookUrl == null ? "" : slackWebhookUrl.strip();
        if (!slackWebhookUrl.isEmpty()) {
            try {
                URI uri = URI.create(slackWebhookUrl);
                if (!"https".equals(uri.getScheme())
                        || !"hooks.slack.com".equals(uri.getHost())
                        || !uri.getPath().startsWith("/services/")
                        || uri.getUserInfo() != null
                        || uri.getQuery() != null
                        || uri.getFragment() != null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Slack Incoming Webhook URL 형식이 올바르지 않습니다");
            }
        }
    }

    @Override
    public String toString() {
        return "OperatorAlertProperties[configured=" + !slackWebhookUrl.isEmpty() + "]";
    }
}
