package com.nsu.capstone.verification.externalaccount.application;

import com.nsu.capstone.admin.artist.application.ExternalAccountLedgerSource;
import com.nsu.capstone.admin.artist.domain.ExternalAccountStanding;
import com.nsu.capstone.admin.artist.domain.ExternalPlatform;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccount;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountProvider;
import com.nsu.capstone.verification.externalaccount.repository.ExternalAccountRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 관리자 API에 외부 계정 연결을 내주는 입구(ADR admin_system/00 10번). 플랫폼 계정 ID는 내주지 않는다. */
@Component
@RequiredArgsConstructor
class AdminExternalAccountLedger implements ExternalAccountLedgerSource {

    private final ExternalAccountRepository accounts;

    @Override
    public List<ExternalAccountStanding> standing(UUID artistId) {
        return accounts.findByArtist(artistId).stream()
                .map(AdminExternalAccountLedger::standingOf)
                .toList();
    }

    private static ExternalAccountStanding standingOf(ExternalAccount account) {
        return new ExternalAccountStanding(
                platformOf(account.provider()), account.connectedAt(), account.refreshedAt());
    }

    // default를 두지 않는다. 플랫폼이 늘면 여기서 컴파일이 깨진다
    private static ExternalPlatform platformOf(ExternalAccountProvider provider) {
        return switch (provider) {
            case YOUTUBE -> ExternalPlatform.YOUTUBE;
            case SPOTIFY -> ExternalPlatform.SPOTIFY;
        };
    }
}
