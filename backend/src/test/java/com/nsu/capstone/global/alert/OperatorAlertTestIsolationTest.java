package com.nsu.capstone.global.alert;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 알림 전송기를 바꾸지 않은 통합 테스트가 실행 환경의 Webhook으로 보내지 않게, Gradle 테스트에서는 전송기가 꺼져 있다. */
class OperatorAlertTestIsolationTest {

    @Test
    void 상속한_환경으로_만든_전송기는_꺼져_있다() {
        new ApplicationContextRunner()
                .withUserConfiguration(OperatorAlertConfig.class, SlackWebhookClient.class)
                .run(context -> {
                    // 실패 메시지에 비밀 값이 찍히지 않게 참·거짓만 단언한다
                    assertThat(context.getStartupFailure() == null)
                            .as("알림 설정이 기동한다")
                            .isTrue();
                    assertThat(context.getBean(OperatorAlertSender.class).enabled())
                            .as("전송기가 켜져 있다")
                            .isFalse();
                });
    }
}
