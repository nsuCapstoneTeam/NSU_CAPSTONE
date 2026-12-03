package com.nsu.capstone.admin.artist.domain;

import java.time.Instant;

/** 지금 있는 플랫폼 연결 하나. 플랫폼 계정 ID와 URL은 담지 않는다(계약 12 §3). */
public record ExternalAccountStanding(ExternalPlatform platform, Instant connectedAt, Instant lastConfirmedAt) {}
