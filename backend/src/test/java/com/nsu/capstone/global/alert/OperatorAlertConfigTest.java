package com.nsu.capstone.global.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

class OperatorAlertConfigTest {

    private static final String SECRET = "https://hooks.slack.com/services/test-only/secret";

    // 상속한 환경 변수와 system property를 빼고, 각 테스트가 준 값만 읽는다
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> {
                MutablePropertySources sources = context.getEnvironment().getPropertySources();
                sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
            })
            .withUserConfiguration(OperatorAlertConfig.class, SlackWebhookClient.class);

    @Test
    void 지금_환경_변수만_둔_서버는_알림이_그대로_켜진다() {
        runner.withPropertyValues("VERIFICATION_SLACK_WEBHOOK_URL=" + SECRET, "VERIFICATION_ALERT_TIMEOUT=700ms")
                .run(context -> {
                    OperatorAlertSender sender = context.getBean(OperatorAlertSender.class);
                    assertThat(sender.enabled()).isTrue();
                    assertThat(sender.timeout()).isEqualTo(Duration.ofMillis(700));
                });
    }

    @Test
    void Webhook이_없으면_알림만_꺼지고_제한_시간의_기본값은_3초다() {
        runner.withPropertyValues("VERIFICATION_SLACK_WEBHOOK_URL=").run(context -> {
            OperatorAlertSender sender = context.getBean(OperatorAlertSender.class);
            assertThat(sender.enabled()).isFalse();
            assertThat(sender.timeout()).isEqualTo(Duration.ofSeconds(3));
        });
    }

    @Test
    void Slack_Webhook이_아닌_주소와_1ms_미만의_제한_시간은_기동에_실패한다() {
        for (String invalid : List.of(
                "operator-alert.slack-webhook-url=http://example.com/secret",
                "operator-alert.slack-webhook-url=https://hooks.slack.com/services/test-only/secret?query=1",
                "operator-alert.timeout=0s")) {
            runner.withPropertyValues(invalid)
                    .run(context -> assertThat(context).hasFailed());
        }
    }

    @Test
    void 설정_객체의_문자열에는_Webhook_주소가_없다() {
        assertThat(new OperatorAlertProperties(SECRET, Duration.ofSeconds(3)).toString())
                .doesNotContain(SECRET);
    }
}
