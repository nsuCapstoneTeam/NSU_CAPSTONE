package com.nsu.capstone.profileimage;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("profile-image")
record ProfileImageProperties(
        Storage storage, Duration urlTtl, Duration intentGrace, int decodeSlots, Duration decodeSlotWait) {

    record Storage(
            boolean enabled,
            String bucket,
            String region,
            String endpoint,
            Duration apiCallAttemptTimeout,
            Duration apiCallTimeout) {}
}
