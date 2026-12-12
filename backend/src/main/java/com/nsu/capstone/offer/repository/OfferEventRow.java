package com.nsu.capstone.offer.repository;

import com.nsu.capstone.event.domain.EventDetails;
import com.nsu.capstone.event.domain.EventStatus;
import com.nsu.capstone.event.domain.Visibility;
import java.time.Instant;

/** 아티스트 목록이 함께 읽는 행사 요약의 원본(계약 22 §3.2). 예산·설명·등록자 정보는 읽지 않는다. */
public record OfferEventRow(
        String name,
        EventStatus status,
        Visibility visibility,
        Instant startAt,
        Instant endAt,
        int performanceMinutes,
        String regionCode,
        String venue,
        long revision,
        EventDetails details) {}
