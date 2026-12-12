package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 인덱스(계약 21 §10 "인덱스"). 조회·삭제·탈퇴 파기의 조건이 기본 키 인덱스를 쓴다. 표가 작아도 계획이 보이도록 순차 탐색을 끈다. */
class EvidenceVerificationWishIndexIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 아티스트_조건의_조회와_삭제와_탈퇴_파기는_순차_탐색_없이_인덱스를_쓴다() {
        insertRow(artist, "BUSINESS_REGISTRATION");
        String id = artist.getId().toString();

        List<String> plans = new ArrayList<>();
        plans.add(plan("SELECT verification_type, wished_at FROM evidence_verification_wishes WHERE artist_id = '" + id
                + "'"));
        plans.add(plan("DELETE FROM evidence_verification_wishes WHERE artist_id = '" + id
                + "' AND verification_type = 'BUSINESS_REGISTRATION'"));
        plans.add(plan("DELETE FROM evidence_verification_wishes WHERE artist_id = '" + id + "'"));

        assertThat(plans)
                .allSatisfy(plan ->
                        assertThat(plan).doesNotContain("Seq Scan").contains("evidence_verification_wishes_pkey"));
    }

    private String plan(String statement) {
        return jdbcTemplate.execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try (Statement sql = connection.createStatement()) {
                sql.execute("SET LOCAL enable_seqscan = off");
                StringBuilder plan = new StringBuilder();
                try (ResultSet rows = sql.executeQuery("EXPLAIN " + statement)) {
                    while (rows.next()) {
                        plan.append(rows.getString(1)).append('\n');
                    }
                }
                return plan.toString();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        });
    }
}
