package com.nsu.capstone.verification.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.withdrawal.WithdrawalOverlapTestBase;
import java.util.UUID;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** 운영자의 증빙 기록 SQL이 탈퇴와 겹쳐도 증빙과 감사 기록이 남지 않는다(ADR authentication/02 D5, Verification). */
class EvidenceWithdrawalOverlapIntegrationTest extends WithdrawalOverlapTestBase {

    private static final String TYPE = "OFFICIAL_ACTIVITY";

    @Test
    void 탈퇴가_먼저_커밋하면_기록_SQL은_아무것도_넣지_않는다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        EvidenceRunbook runbook = new EvidenceRunbook(jdbcTemplate);
        long seen = runbook.seenEvents(artist.getId(), TYPE);

        Future<Integer> record = writeDuringWithdrawal(
                artist, () -> runbook.record(UUID.randomUUID(), seen, artist.getId(), TYPE, "octocat"));

        assertThat(record.get()).isZero();
        assertNoEvidence(artist);
    }

    @Test
    void 기록_SQL이_먼저면_탈퇴가_교착_없이_기다렸다가_지운다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        EvidenceRunbook runbook = new EvidenceRunbook(jdbcTemplate);
        long seen = runbook.seenEvents(artist.getId(), TYPE);

        int recorded = withdrawalDuringWrite(
                artist,
                "evidence_verifications",
                () -> runbook.record(UUID.randomUUID(), seen, artist.getId(), TYPE, "octocat"));

        assertThat(recorded).isOne();
        assertNoEvidence(artist);
    }

    private void assertNoEvidence(User artist) {
        assertThat(count("evidence_verifications", "artist_id", artist)).isZero();
        assertThat(count("evidence_verification_audit_events", "artist_id", artist))
                .isZero();
    }
}
