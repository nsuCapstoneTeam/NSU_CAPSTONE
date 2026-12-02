package com.nsu.capstone.admin.artist.domain;

import com.nsu.capstone.identity.domain.UserStatus;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 관리자 아티스트 요약(계약 12 §3). 두 목록의 순서는 항목과 플랫폼의 선언 순서다. */
public record AdminArtistView(
        UUID artistId,
        UserStatus accountStatus,
        List<EvidenceStanding> evidence,
        List<ExternalAccountStanding> externalAccounts) {

    public AdminArtistView {
        evidence = evidence.stream()
                .sorted(Comparator.comparing(EvidenceStanding::verificationType))
                .toList();
        externalAccounts = externalAccounts.stream()
                .sorted(Comparator.comparing(ExternalAccountStanding::platform))
                .toList();
    }
}
