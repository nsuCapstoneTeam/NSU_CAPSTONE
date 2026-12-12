package com.nsu.capstone.offer.domain;

/** 섭외 건의 상태. 수락을 만들면 값이 더해진다(계약 22 §2.4). */
public enum OfferStatus {
    SENT,
    CANCELLED,
    REJECTED
}
