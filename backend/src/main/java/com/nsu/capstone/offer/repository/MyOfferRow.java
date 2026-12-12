package com.nsu.capstone.offer.repository;

/** 아티스트 목록의 한 행. 섭외 건과 지금의 행사 요약이다. */
public record MyOfferRow(OfferRow offer, OfferEventRow event) {}
