package com.nsu.capstone.identity.verification.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

class VerificationTimingPropertiesTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(VerificationProviderConfig.class)
            .withBean(RestClient.Builder.class, RestClient::builder);

    @Test
    void bindsDefaultsAndOverridesAndProtectsRecoveryMargin() {
        runner.run(context -> {
            var properties = context.getBean(VerificationTimingProperties.class);
            assertEquals(Duration.ofSeconds(3), properties.connectTimeout());
            assertEquals(Duration.ofSeconds(10), properties.readTimeout());
            assertEquals(Duration.ofSeconds(15), properties.pendingRecovery());
        });
        runner.withPropertyValues(
                        "auth.verification.timing.connect-timeout=2s",
                        "auth.verification.timing.read-timeout=5s",
                        "auth.verification.timing.pending-recovery=8s")
                .run(context -> assertEquals(
                        Duration.ofSeconds(8),
                        context.getBean(VerificationTimingProperties.class).pendingRecovery()));
        for (String invalid : List.of("connect-timeout=0s", "read-timeout=-1s", "pending-recovery=13s")) {
            runner.withPropertyValues("auth.verification.timing." + invalid)
                    .run(context -> assertThat(context).hasFailed());
        }
    }
}
