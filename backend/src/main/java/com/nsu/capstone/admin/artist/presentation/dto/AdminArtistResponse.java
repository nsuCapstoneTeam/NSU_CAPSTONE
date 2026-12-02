package com.nsu.capstone.admin.artist.presentation.dto;

import com.nsu.capstone.admin.artist.domain.AdminArtistView;
import com.nsu.capstone.admin.artist.domain.EvidenceStanding;
import com.nsu.capstone.admin.artist.domain.EvidenceVerificationType;
import com.nsu.capstone.admin.artist.domain.ExternalAccountStanding;
import com.nsu.capstone.admin.artist.domain.ExternalPlatform;
import com.nsu.capstone.identity.domain.UserStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/** 요약 응답(계약 12 §3). */
public record AdminArtistResponse(
        UUID artistId, UserStatus accountStatus, List<Evidence> evidence, List<ExternalAccount> externalAccounts) {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public record Evidence(EvidenceVerificationType verificationType, OffsetDateTime verifiedAt) {
        static Evidence from(EvidenceStanding standing) {
            return new Evidence(standing.verificationType(), seoul(standing.verifiedAt()));
        }
    }

    public record ExternalAccount(
            ExternalPlatform platform, OffsetDateTime connectedAt, OffsetDateTime lastConfirmedAt) {
        static ExternalAccount from(ExternalAccountStanding standing) {
            return new ExternalAccount(
                    standing.platform(), seoul(standing.connectedAt()), seoul(standing.lastConfirmedAt()));
        }
    }

    public static AdminArtistResponse from(AdminArtistView view) {
        return new AdminArtistResponse(
                view.artistId(),
                view.accountStatus(),
                view.evidence().stream().map(Evidence::from).toList(),
                view.externalAccounts().stream().map(ExternalAccount::from).toList());
    }

    private static OffsetDateTime seoul(Instant instant) {
        return instant.atZone(SEOUL).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS);
    }
}
