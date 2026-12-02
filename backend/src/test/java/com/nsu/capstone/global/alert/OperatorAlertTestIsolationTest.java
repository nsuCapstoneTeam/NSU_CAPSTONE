package com.nsu.capstone.global.alert;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 알림 전송기를 바꾸지 않은 통합 테스트가 실행 환경의 Webhook으로 보내지 않게, Gradle 테스트는 그 값을 넘겨받지 않는다. */
class OperatorAlertTestIsolationTest {

    @Test
    void 테스트_JVM은_실행_환경의_Webhook_주소를_넘겨받지_않는다() {
        String webhook = System.getenv("VERIFICATION_SLACK_WEBHOOK_URL");

        // 실패 메시지에 비밀 값이 찍히지 않게 참·거짓만 단언한다
        assertThat(webhook == null || webhook.isEmpty())
                .as("VERIFICATION_SLACK_WEBHOOK_URL이 비어 있다")
                .isTrue();
    }
}
