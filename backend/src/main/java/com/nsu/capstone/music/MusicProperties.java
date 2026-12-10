package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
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
        Registry registry,
        AiRejection aiRejection,
        Playback playback) {

    /** 앞단 nginx의 곡 업로드 location이 응답을 기다리는 시간. backend/README.md의 proxy_read_timeout과 같은 값이다. */
    static final Duration FRONT_PROXY_READ_TIMEOUT = Duration.ofSeconds(150);

    /** db_timeouts/00의 잠금 대기 최댓값. `global.config`의 상수는 package-private이라 같은 값을 두고 테스트로 고정한다. */
    static final Duration MAX_WRITE_WAIT = Duration.ofSeconds(5);

    private static final Duration MIN_WRITE_WAIT = Duration.ofMillis(1);

    MusicProperties {
        // 자리가 없으면 업로드와 등록 정보 제출이 모두 503이다
        if (parseSlots < 1) {
            throw new IllegalStateException("music.parse-slots는 1 이상이어야 한다");
        }
        // 등록 정보 제출은 등록증을 저장해야 끝난다
        if (registry.provider() != Registry.Provider.NONE && !storage.enabled()) {
            throw new IllegalStateException("music.registry.provider를 켜려면 music.storage.enabled=true여야 한다");
        }
        // 저장소를 켜야 기동 때 영구 삭제를 검사한다. 버전 관리 버킷이면 지운 곡의 원본과 실명 서류가 남는다(ADR music_upload/05 §12)
        if (aiRejection.deleteEnabled() && !storage.enabled()) {
            throw new IllegalStateException("music.ai-rejection.delete-enabled=true면 music.storage.enabled=true여야 한다");
        }
        // 자동 삭제는 Spring이 통과시킨 MP3를 AI도 통과한다는 데 기댄다. 길이를 넓히면 AI의 길이 거절로 원본과 권리 서류가 지워진다(ADR music_upload/05 §3·§12)
        if (aiRejection.deleteEnabled()
                && (audio.minDuration().compareTo(AiRejection.SHORTEST_ACCEPTED_AUDIO) < 0
                        || audio.maxDuration().compareTo(AiRejection.LONGEST_ACCEPTED_AUDIO) > 0)) {
            throw new IllegalStateException("music.ai-rejection.delete-enabled=true면 music.audio.min-duration은 "
                    + AiRejection.SHORTEST_ACCEPTED_AUDIO.toSeconds() + "초 이상, music.audio.max-duration은 "
                    + AiRejection.LONGEST_ACCEPTED_AUDIO.toSeconds() + "초 이하여야 한다");
        }
        // 서명할 원본이 저장소에 있다. 꺼진 저장소로 재생을 켜면 모든 재생 요청이 서명 실패다(ADR recommendation_generation/03 D2)
        if (playback.enabled() && !storage.enabled()) {
            throw new IllegalStateException("music.playback.enabled=true면 music.storage.enabled=true여야 한다");
        }
        // 5초를 넘으면 잠금 대기보다 statement_timeout이 먼저 걸릴 수 있고, 1ms 미만이면 모든 곡 쓰기가 마감 지남이다(ADR music_upload/07 D5)
        if (writeWait.compareTo(MIN_WRITE_WAIT) < 0 || writeWait.compareTo(MAX_WRITE_WAIT) > 0) {
            throw new IllegalStateException("music.write-wait는 " + MIN_WRITE_WAIT.toMillis() + "ms 이상 "
                    + MAX_WRITE_WAIT.toSeconds() + "초 이하여야 한다");
        }
        // 한 트랜잭션은 음원 1개와 이용허락서를 올린다. 저장이 모두 느려도 트랜잭션 수명 안에서 실패로 끝나야 한다(ADR §5)
        int filesPerUpload = 1 + license.maxFiles();
        if (storage.apiCallTimeout().multipliedBy(filesPerUpload).compareTo(transactionTimeout) >= 0) {
            throw new IllegalStateException(
                    filesPerUpload + " × music.storage.api-call-timeout은 " + "music.transaction-timeout보다 짧아야 한다");
        }
        // 앱이 답하기 전에 앞단이 504로 끊지 않아야 한다. 가장 긴 요청은 두 번 기다리고, 트랜잭션 수명을 다 쓴 뒤, 정리 삭제를 한 번 부른다(ADR §5)
        Duration slowestResponse =
                parseSlotWait.plus(writeWait).plus(transactionTimeout).plus(storage.apiCallTimeout());
        if (slowestResponse.compareTo(FRONT_PROXY_READ_TIMEOUT) >= 0) {
            throw new IllegalStateException("music.parse-slot-wait, music.write-wait, music.transaction-timeout, "
                    + "music.storage.api-call-timeout의 합 " + slowestResponse.toSeconds()
                    + "초는 앞단 nginx의 proxy_read_timeout "
                    + FRONT_PROXY_READ_TIMEOUT.toSeconds() + "초보다 짧아야 한다");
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

        /** 곡에 남기는 버전의 최대 길이(V19 {@code rights_warranty_version}) */
        private static final int MAX_STORED_LENGTH = 64;

        RightsWarranty {
            // 빈 환경 변수는 기본값으로 바뀌지 않는다. 비면 빈 버전의 동의가 통과하고, 길면 저장에서 실패한다
            String requested = version.substring(version.indexOf(':') + 1);
            if (!StringUtils.hasText(requested) || requested.length() > MAX_STORED_LENGTH) {
                throw new IllegalStateException(
                        "music.rights-warranty.version의 버전은 비어 있지 않고 " + MAX_STORED_LENGTH + "자 이내여야 한다");
            }
        }

        /** 요청이 보내는 값 */
        String requestVersion() {
            return version.substring(version.indexOf(':') + 1);
        }
    }

    record Registry(Provider provider, Demo demo, int hourlyLookupLimit) {

        Registry {
            if (provider == Provider.DEMO) {
                demo.requireUsable();
            }
        }

        enum Provider {
            /** 조회하지 않는다. */
            NONE,
            /** 시연용 가상 등록부 */
            DEMO
        }
    }

    /** 가상 등록부의 레코드 한 건 */
    record Demo(String registrationNumber, String classification, String title, String holderName) {

        /** 실제 등록번호와 겹칠 수 없게 하는 접두어 */
        private static final String NUMBER_PREFIX = "DEMO-";

        /** 시연이 늘 실패하거나 실제 번호와 겹칠 수 있는 레코드로는 서버를 띄우지 않는다(ADR §9). */
        private void requireUsable() {
            requireValue("registration-number", registrationNumber);
            requireValue("classification", classification);
            requireValue("title", title);
            requireValue("holder-name", holderName);
            if (!RegistryMatch.isMusic(classification)) {
                throw new IllegalStateException("music.registry.demo.classification은 음악 저작물의 분류 값이어야 한다");
            }
            if (!registrationNumber.startsWith(NUMBER_PREFIX) || !isAsSubmitted(registrationNumber)) {
                throw new IllegalStateException("music.registry.demo.registration-number는 " + NUMBER_PREFIX + "로 시작하고 "
                        + RegistrationNumber.MAX_LENGTH + "자 이내이며 앞뒤에 공백이나 보이지 않는 글자가 없어야 한다");
            }
        }

        /** 조회는 제출 값을 정리한 뒤 비교한다. 정리하면 달라지는 번호는 어떤 제출과도 일치하지 않는다. */
        private static boolean isAsSubmitted(String number) {
            try {
                return RegistrationNumber.of(number).value().equals(number);
            } catch (BusinessException e) {
                return false;
            }
        }

        private static void requireValue(String key, String value) {
            if (!StringUtils.hasText(value)) {
                throw new IllegalStateException(
                        "music.registry.provider=DEMO면 music.registry.demo." + key + "를 채워야 한다");
            }
        }
    }

    record License(int maxFiles, DataSize maxSize) {

        /** DB가 받는 서류 크기의 상한(V19 {@code ck_music_rights_licenses_size}) */
        private static final DataSize STORABLE = DataSize.ofMegabytes(5);

        License {
            // 넘는 서류는 S3에 올린 뒤 저장에서 실패한다
            if (maxSize.compareTo(STORABLE) > 0) {
                throw new IllegalStateException("music.license.max-size는 " + STORABLE.toMegabytes() + "MB 이하여야 한다");
            }
        }
    }

    record Audio(Duration minDuration, Duration maxDuration, DataSize maxId3v2Size) {

        Audio {
            // 뒤집힌 범위로 뜨면 모든 업로드가 길이 검사에서 거절된다
            if (minDuration.compareTo(maxDuration) > 0) {
                throw new IllegalStateException("music.audio.min-duration은 music.audio.max-duration보다 길 수 없다");
            }
        }
    }

    /** 재생 주소(ADR recommendation_generation/03 D2·D4) */
    record Playback(boolean enabled, Duration urlTtl) {

        private static final Duration SHORTEST_TTL = Duration.ofMinutes(1);

        /** SSOT STORAGE-103의 Signed URL 만료 상한 */
        private static final Duration LONGEST_TTL = Duration.ofMinutes(10);

        Playback {
            // 1초처럼 짧으면 응답한 주소가 이미 만료될 수 있고, 10분을 넘으면 SSOT를 어긴다(ADR recommendation_generation/03 D4)
            if (urlTtl.compareTo(SHORTEST_TTL) < 0 || urlTtl.compareTo(LONGEST_TTL) > 0) {
                throw new IllegalStateException("music.playback.url-ttl은 " + SHORTEST_TTL.toMinutes() + "분 이상 "
                        + LONGEST_TTL.toMinutes() + "분 이하여야 한다");
            }
        }
    }

    /** AI가 입력을 거절한 곡의 처리(ADR music_upload/05) */
    record AiRejection(boolean deleteEnabled, Duration period) {

        private static final Duration SHORTEST_PERIOD = Duration.ofDays(1);

        private static final Duration LONGEST_PERIOD = Duration.ofDays(30);

        /** AI의 길이 검사를 통과하는 업로드 길이의 범위(ADR music_upload/05 §3) */
        static final Duration SHORTEST_ACCEPTED_AUDIO = Duration.ofSeconds(56);

        static final Duration LONGEST_ACCEPTED_AUDIO = Duration.ofSeconds(60);

        AiRejection {
            // 단위를 빠뜨린 값(7은 7ms)이면 거절한 파일의 재업로드를 막지 못하고, 아주 큰 값은 거절 기록 조회가 실패한다
            if (period.compareTo(SHORTEST_PERIOD) < 0 || period.compareTo(LONGEST_PERIOD) > 0) {
                throw new IllegalStateException("music.ai-rejection.period는 " + SHORTEST_PERIOD.toDays() + "일 이상 "
                        + LONGEST_PERIOD.toDays() + "일 이하여야 한다");
            }
        }
    }
}
