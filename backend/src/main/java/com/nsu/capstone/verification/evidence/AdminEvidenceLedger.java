package com.nsu.capstone.verification.evidence;

import com.nsu.capstone.admin.artist.application.EvidenceLedgerSource;
import com.nsu.capstone.admin.artist.application.HistoryPage;
import com.nsu.capstone.admin.artist.application.HistoryWindow;
import com.nsu.capstone.admin.artist.domain.EvidenceEvent;
import com.nsu.capstone.admin.artist.domain.EvidenceEventType;
import com.nsu.capstone.admin.artist.domain.EvidenceRevokeReason;
import com.nsu.capstone.admin.artist.domain.EvidenceStanding;
import com.nsu.capstone.admin.artist.domain.EvidenceVerificationType;
import com.nsu.capstone.admin.auth.OperatorLogin;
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

    @Override
    public HistoryPage<EvidenceEvent> history(UUID artistId, HistoryWindow window) {
        List<EvidenceEvent> items = jdbc.sql("""
                        SELECT id, evidence_verification_id, verification_type, event_type, operator, reason, occurred_at
                        FROM evidence_verification_audit_events
                        WHERE artist_id = :artistId
                        ORDER BY occurred_at DESC, id DESC
                        LIMIT :size OFFSET :offset
                        """)
                .param("artistId", artistId)
                .param("size", window.size())
                .param("offset", window.offset())
                .query((row, number) -> {
                    String reason = row.getString("reason");
                    return new EvidenceEvent(
                            row.getObject("id", UUID.class),
                            row.getObject("evidence_verification_id", UUID.class),
                            EvidenceVerificationType.valueOf(row.getString("verification_type")),
                            EvidenceEventType.valueOf(row.getString("event_type")),
                            new OperatorLogin(row.getString("operator")),
                            reason == null ? null : EvidenceRevokeReason.valueOf(reason),
                            row.getObject("occurred_at", OffsetDateTime.class).toInstant());
                })
                .list();
        long total = jdbc.sql("SELECT count(*) FROM evidence_verification_audit_events WHERE artist_id = :artistId")
                .param("artistId", artistId)
                .query(Long.class)
                .single();
        return HistoryPage.of(items, window, total);
    }
}
