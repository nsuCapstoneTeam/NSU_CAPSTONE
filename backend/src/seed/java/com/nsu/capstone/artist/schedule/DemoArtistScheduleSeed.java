package com.nsu.capstone.artist.schedule;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 회차 시드의 공연 가능 일정. 저장 메서드와 본문 타입이 package-private라 seed 소스의 같은 패키지에 둔다(ADR demo_environment/03 §6). */
public final class DemoArtistScheduleSeed {

    private DemoArtistScheduleSeed() {}

    /** 행사 시간대를 덮는 하루 12:00~23:00의 {@code AVAILABLE} 일정 하나를 더한다. */
    public static void addAvailable(ArtistSchedules schedules, UUID artistId, LocalDate date) {
        schedules.add(
                artistId,
                new ArtistScheduleBatchRequest(List.of(new ArtistScheduleRequest(
                        date.toString(), "12:00", date.toString(), "23:00", "AVAILABLE", null))));
    }
}
