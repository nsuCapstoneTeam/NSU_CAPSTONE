package com.nsu.capstone.stageplan;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("stage-plan")
record StagePlanProperties(
        Storage storage, Duration urlTtl, Duration intentGrace, int uploadSlots, Duration uploadSlotWait) {

    record Storage(
            boolean enabled,
            String bucket,
            String region,
            String endpoint,
            Duration apiCallAttemptTimeout,
            Duration apiCallTimeout) {}
}
