package com.nsu.capstone.music;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nsu.capstone.music.domain.RightsBasis;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** 곡 응답(04 §1.1). 신고 네 칸은 신고가 없는 시연 시드 곡에서 {@code null}이다. */
record MusicView(
        UUID musicId,
        String title,
        @JsonProperty("isCover") Boolean isCover,
        @JsonProperty("isOwnComposition") Boolean isOwnComposition,
        Boolean hasThirdPartyRights,
        @JsonProperty("isCollectivelyManaged") Boolean isCollectivelyManaged,
        Rights rights,
        AudioStatus audioStatus,
        String createdAt) {

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(ZoneId.of("Asia/Seoul"));

    static String timestamp(Instant instant) {
        return TIMESTAMP.format(instant);
    }

    record Rights(
            RightsBasis basis,
            @JsonProperty("isRegistrationMatched") boolean isRegistrationMatched,
            String registrySource,
            @JsonProperty("isSuspended") boolean isSuspended) {}

    /** 음원 처리 상태. {@code music_audio_revisions.processing_status}의 값이다. */
    enum AudioStatus {
        PROCESSING,
        ACTIVE,
        FAILED
    }
}
