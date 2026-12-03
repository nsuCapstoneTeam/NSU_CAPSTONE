package com.nsu.capstone.admin.artist.domain;

import java.time.Instant;

/** 지금 있는 증빙 확인 기록 하나. */
public record EvidenceStanding(EvidenceVerificationType verificationType, Instant verifiedAt) {}
