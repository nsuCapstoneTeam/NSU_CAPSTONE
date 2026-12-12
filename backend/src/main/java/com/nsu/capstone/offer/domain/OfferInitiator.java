package com.nsu.capstone.offer.domain;

/** 섭외 건을 보낸 쪽. 지원은 아티스트가, 섭외 요청은 행사 등록자가 보낸다(계약 22 §2.4). */
public enum OfferInitiator {
    ARTIST,
    EVENT_PARTNER
}
