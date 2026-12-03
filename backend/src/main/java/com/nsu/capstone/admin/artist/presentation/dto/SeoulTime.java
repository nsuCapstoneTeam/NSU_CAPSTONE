package com.nsu.capstone.admin.artist.presentation.dto;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** 응답의 시각 표기: `Asia/Seoul` 오프셋, 초 단위(00 §4). */
final class SeoulTime {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private SeoulTime() {}

    static OffsetDateTime of(Instant instant) {
        return instant.atZone(SEOUL).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS);
    }
}
