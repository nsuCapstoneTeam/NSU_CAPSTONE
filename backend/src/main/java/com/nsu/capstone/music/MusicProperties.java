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
        int writePermits,
        Registry registry) {

    MusicProperties {
        // 한 트랜잭션은 음원 1개와 이용허락서를 올린다. 저장이 모두 느려도 트랜잭션 수명 안에서 실패로 끝나야 한다(ADR §5)
        int filesPerUpload = 1 + license.maxFiles();
        if (storage.apiCallTimeout().multipliedBy(filesPerUpload).compareTo(transactionTimeout) >= 0) {
            throw new IllegalStateException(
                    filesPerUpload + " × music.storage.api-call-timeout은 " + "music.transaction-timeout보다 짧아야 한다");
        }
    }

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

    record Registry(Provider provider, Demo demo, int hourlyLookupLimit) {

        enum Provider {
            /** 조회하지 않는다. */
            NONE,
            /** 시연용 가상 등록부 */
            DEMO
        }
    }

    /** 가상 등록부의 레코드 한 건 */
    record Demo(String registrationNumber, String classification, String title, String holderName) {}

    record License(int maxFiles, DataSize maxSize) {}

    record Audio(Duration minDuration, Duration maxDuration, DataSize maxId3v2Size) {}
}
