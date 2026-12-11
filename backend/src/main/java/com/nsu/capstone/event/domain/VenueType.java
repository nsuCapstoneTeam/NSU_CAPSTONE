package com.nsu.capstone.event.domain;

/** 장소 종류(03 §3.3). 공연하는 공간의 종류다. 추천 입력이 아니라서 {@link MusicChoice}에 넣지 않는다(ADR 08). */
public enum VenueType {
    PERFORMANCE_HALL,
    OUTDOOR,
    CAFE_BAR,
    HOTEL_WEDDING_HALL,
    SCHOOL_AUDITORIUM,
    OTHER
}
