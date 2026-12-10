package com.nsu.capstone.artist.schedule;

import java.time.LocalDateTime;

/** 일정을 읽을 시간대 {@code [start, end]}. 시각은 Asia/Seoul 벽시계 값이다. */
public record ScheduleWindow(LocalDateTime start, LocalDateTime end) {}
