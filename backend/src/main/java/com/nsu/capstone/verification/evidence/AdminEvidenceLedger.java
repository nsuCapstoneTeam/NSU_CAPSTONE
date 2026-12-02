package com.nsu.capstone.verification.evidence;

import com.nsu.capstone.admin.artist.application.EvidenceLedgerSource;
import com.nsu.capstone.admin.artist.domain.EvidenceStanding;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 관리자 API에 증빙 확인 기록을 내주는 입구(ADR admin_system/00 10번). */
@Component
class AdminEvidenceLedger implements EvidenceLedgerSource {

    @Override
    public List<EvidenceStanding> standing(UUID artistId) {
        return List.of();
    }
}
