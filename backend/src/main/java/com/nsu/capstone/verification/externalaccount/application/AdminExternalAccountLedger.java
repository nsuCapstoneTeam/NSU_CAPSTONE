package com.nsu.capstone.verification.externalaccount.application;

import com.nsu.capstone.admin.artist.application.ExternalAccountLedgerSource;
import com.nsu.capstone.admin.artist.domain.ExternalAccountStanding;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 관리자 API에 외부 계정 연결을 내주는 입구(ADR admin_system/00 10번). */
@Component
class AdminExternalAccountLedger implements ExternalAccountLedgerSource {

    @Override
    public List<ExternalAccountStanding> standing(UUID artistId) {
        return List.of();
    }
}
