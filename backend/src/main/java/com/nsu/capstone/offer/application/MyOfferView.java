package com.nsu.capstone.offer.application;

import com.nsu.capstone.offer.repository.OfferEventRow;
import com.nsu.capstone.offer.repository.OfferRow;

/** 아티스트 목록의 항목 하나. {@code reduced}면 장소와 선택정보를 내보내지 않는다(ADR offers/00 결정 11). */
public record MyOfferView(OfferRow offer, OfferEventRow event, boolean reduced) {}
