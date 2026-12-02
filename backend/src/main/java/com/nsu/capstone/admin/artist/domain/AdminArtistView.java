package com.nsu.capstone.admin.artist.domain;

import com.nsu.capstone.identity.domain.UserStatus;
import java.util.List;
import java.util.UUID;

/** 관리자 아티스트 요약(계약 12 §3). */
public record AdminArtistView(
        UUID artistId,
        UserStatus accountStatus,
        List<EvidenceStanding> evidence,
        List<ExternalAccountStanding> externalAccounts) {}
