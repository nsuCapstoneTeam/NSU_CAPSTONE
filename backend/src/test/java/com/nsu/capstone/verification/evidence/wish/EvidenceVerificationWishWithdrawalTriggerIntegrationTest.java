package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 탈퇴 파기와 격리 수준(계약 21 §6.3, §10 "탈퇴 파기"·"격리 수준"). */
class EvidenceVerificationWishWithdrawalTriggerIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    User otherArtist;

    @BeforeEach
    void saveRows() {
        otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertRow(artist, "BUSINESS_REGISTRATION");
        insertRow(artist, "OFFICIAL_ACTIVITY");
        insertRow(otherArtist, "BUSINESS_REGISTRATION");
    }

    @Test
    void 탈퇴_파기_탈퇴하면_그_아티스트의_행이_모두_없고_다른_아티스트의_행은_그대로다() {
        changeStatus(artist, "WITHDRAWN");

        assertThat(rows(artist)).isZero();
        assertThat(pairs()).containsExactly(otherArtist.getId() + " BUSINESS_REGISTRATION");
    }

    @Test
    void 탈퇴_파기_롤백하면_행이_남는다() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'");
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }

        assertThat(rows(artist)).isEqualTo(2);
    }

    @Test
    void 탈퇴_파기_정지하면_행이_남는다() {
        changeStatus(artist, "SUSPENDED");

        assertThat(rows(artist)).isEqualTo(2);
    }

    @Test
    void 탈퇴_파기_이미_탈퇴한_사용자를_다시_탈퇴로_바꾸는_READ_COMMITTED_UPDATE는_성공하고_행_변화가_없다() {
        changeStatus(artist, "WITHDRAWN");

        changeStatus(artist, "WITHDRAWN");

        assertThat(pairs()).containsExactly(otherArtist.getId() + " BUSINESS_REGISTRATION");
    }

    @Test
    void 탈퇴_파기_트리거_정의에_상태가_바뀔_때만이라는_조건이_있다() {
        String definition = jdbcTemplate.queryForObject(
                "SELECT pg_get_triggerdef(oid) FROM pg_trigger"
                        + " WHERE tgname = 'trg_users_erase_evidence_verification_wishes_on_withdrawal'",
                String.class);

        assertThat(definition)
                .contains("AFTER UPDATE OF status ON public.users")
                .contains("(new.status)::text = 'WITHDRAWN'::text")
                .contains("(old.status)::text IS DISTINCT FROM 'WITHDRAWN'::text");
    }

    @Test
    void 탈퇴_파기_같은_이름의_임시_표가_있는_연결에서_탈퇴해도_실제_표의_행을_지운다() throws Exception {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute(
                        "CREATE TEMP TABLE evidence_verification_wishes (artist_id uuid, verification_type text)");
                statement.execute("INSERT INTO pg_temp.evidence_verification_wishes VALUES ('" + artist.getId()
                        + "', 'BUSINESS_REGISTRATION')");
                statement.execute("SET search_path = pg_temp, public");

                statement.executeUpdate(
                        "UPDATE public.users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'");

                assertThat(count(statement, "pg_temp.evidence_verification_wishes"))
                        .as("임시 표")
                        .isOne();
            } finally {
                statement.execute("RESET search_path");
                statement.execute("DROP TABLE IF EXISTS pg_temp.evidence_verification_wishes");
            }
        }

        assertThat(rows(artist)).as("실제 표").isZero();
    }

    @Test
    void 격리_수준_REPEATABLE_READ에서_탈퇴하면_예외이고_상태와_행이_그대로다() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement statement = connection.createStatement()) {
                // V40 트리거는 이름이 users의 AFTER UPDATE OF status 트리거 가운데 가장 앞이라 먼저 예외를 낸다
                assertThatThrownBy(() -> statement.executeUpdate(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED")
                        .hasMessageContaining("repeatable read")
                        .hasMessageContaining("증빙 확인 희망 항목 파기");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, artist.getId()))
                .isEqualTo("ACTIVE");
        assertThat(rows(artist)).isEqualTo(2);
    }

    private static long count(Statement statement, String table) throws SQLException {
        try (ResultSet rows = statement.executeQuery("SELECT count(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private List<String> pairs() {
        return jdbcTemplate.queryForList(
                "SELECT artist_id || ' ' || verification_type FROM evidence_verification_wishes", String.class);
    }
}
