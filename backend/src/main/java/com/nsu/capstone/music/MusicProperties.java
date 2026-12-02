package com.nsu.capstone.music;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

/** 곡 기능 설정({@code config/music.properties}) */
@ConfigurationProperties("music")
record MusicProperties(
        Storage storage,
        RightsWarranty rightsWarranty,
        boolean rejectsCollectivelyManaged,
        License license,
        Audio audio,
        Duration transactionTimeout,
        Duration writeWait,
        int parseSlots,
        Duration parseSlotWait,
        int writePermits) {

    record Storage(
            boolean enabled,
            String bucket,
            String region,
            String endpoint,
            Duration apiCallAttemptTimeout,
            Duration apiCallTimeout) {

        Storage {
            if (enabled && !StringUtils.hasText(bucket)) {
                throw new IllegalStateException("music.storage.enabled=true면 music.storage.bucket을 채워야 한다");
            }
        }
    }

    /** {@code 문구 ID:버전} */
    record RightsWarranty(String version) {

        /** 요청이 보내는 값 */
        String requestVersion() {
            return version.substring(version.indexOf(':') + 1);
        }
    }

    record License(int maxFiles, DataSize maxSize) {}

    record Audio(Duration minDuration, Duration maxDuration, DataSize maxId3v2Size) {}
}
