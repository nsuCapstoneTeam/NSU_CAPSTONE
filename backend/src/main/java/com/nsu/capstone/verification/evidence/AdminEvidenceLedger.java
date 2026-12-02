package com.nsu.capstone.verification.evidence;

import com.nsu.capstone.admin.artist.application.EvidenceLedgerSource;
import com.nsu.capstone.admin.artist.domain.EvidenceStanding;
import com.nsu.capstone.admin.artist.domain.EvidenceVerificationType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 관리자 API에 증빙 확인 기록을 내주는 입구(ADR admin_system/00 10번). */
@Component
@RequiredArgsConstructor
class AdminEvidenceLedger implements EvidenceLedgerSource {

    private final JdbcClient jdbc;

    @Override
    public List<EvidenceStanding> standing(UUID artistId) {
        return jdbc.sql("""
                        SELECT verification_type, verified_at FROM evidence_verifications
                        WHERE artist_id = :artistId
                        """)
                .param("artistId", artistId)
                .query((row, number) -> new EvidenceStanding(
                        EvidenceVerificationType.valueOf(row.getString("verification_type")),
                        row.getObject("verified_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
