package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 탈퇴 파기와 격리 수준(계약 18 §6.3, §10 "탈퇴 파기"·"격리 수준"). */
class SavedArtistWithdrawalTriggerIntegrationTest extends SavedArtistIntegrationTestBase {

    User otherPartner;
    User otherArtist;

    @BeforeEach
    void saveFourRows() {
        otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertRow(partner, artist);
        insertRow(partner, otherArtist);
        insertRow(otherPartner, artist);
        insertRow(otherPartner, otherArtist);
    }

    @Test
    void 탈퇴_파기_EVENT_PARTNER가_탈퇴하면_그_사람의_행이_모두_없고_다른_행은_그대로다() {
        changeStatus(partner, "WITHDRAWN");

        assertThat(rows(partner)).isZero();
        assertThat(pairs()).containsExactlyInAnyOrder(pair(otherPartner, artist), pair(otherPartner, otherArtist));
    }

    @Test
    void 탈퇴_파기_아티스트가_탈퇴하면_그_아티스트를_저장한_모든_행이_없다() {
        changeStatus(artist, "WITHDRAWN");

        assertThat(rows(artist)).isZero();
        assertThat(pairs()).containsExactlyInAnyOrder(pair(partner, otherArtist), pair(otherPartner, otherArtist));
    }

    @Test
    void 탈퇴_파기_롤백하면_행이_남는다() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + partner.getId() + "'");
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }

        assertThat(rows(partner)).isEqualTo(2);
    }

    @Test
    void 탈퇴_파기_정지하면_행이_남는다() {
        changeStatus(partner, "SUSPENDED");
        changeStatus(artist, "SUSPENDED");

        assertThat(pairs()).hasSize(4);
    }

    @Test
    void 탈퇴_파기_이미_탈퇴한_사용자를_다시_탈퇴로_바꾸는_READ_COMMITTED_UPDATE는_성공하고_행_변화가_없다() {
        changeStatus(partner, "WITHDRAWN");

        changeStatus(partner, "WITHDRAWN");

        assertThat(pairs()).containsExactlyInAnyOrder(pair(otherPartner, artist), pair(otherPartner, otherArtist));
    }

    @Test
    void 탈퇴_파기_트리거_정의에_상태가_바뀔_때만이라는_조건이_있다() {
        String definition = jdbcTemplate.queryForObject(
                "SELECT pg_get_triggerdef(oid) FROM pg_trigger WHERE tgname = 'trg_users_erase_saved_artists_on_withdrawal'",
                String.class);

        assertThat(definition)
                .contains("AFTER UPDATE OF status ON public.users")
                .contains("(new.status)::text = 'WITHDRAWN'::text")
                .contains("(old.status)::text IS DISTINCT FROM 'WITHDRAWN'::text");
    }

    @Test
    void 탈퇴_파기_이미_탈퇴한_사용자를_REPEATABLE_READ에서_다시_탈퇴로_바꾸면_기존_트리거가_거절한다() throws Exception {
        changeStatus(partner, "WITHDRAWN");

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement statement = connection.createStatement()) {
                assertThatThrownBy(() -> statement.executeUpdate(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + partner.getId() + "'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED")
                        .hasMessageNotContaining("관심 아티스트 파기");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }
    }

    @Test
    void 탈퇴_파기_같은_이름의_임시_표가_있는_연결에서_탈퇴해도_실제_표의_행을_지운다() throws Exception {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("CREATE TEMP TABLE saved_artists (event_partner_id uuid, artist_id uuid)");
                statement.execute("INSERT INTO pg_temp.saved_artists VALUES ('" + partner.getId() + "', '"
                        + artist.getId() + "')");
                statement.execute("SET search_path = pg_temp, public");

                statement.executeUpdate(
                        "UPDATE public.users SET status = 'WITHDRAWN' WHERE id = '" + partner.getId() + "'");

                assertThat(count(statement, "pg_temp.saved_artists")).as("임시 표").isOne();
            } finally {
                statement.execute("RESET search_path");
                statement.execute("DROP TABLE IF EXISTS pg_temp.saved_artists");
            }
        }

        assertThat(rows(partner)).as("실제 표").isZero();
    }

    @Test
    void 격리_수준_REPEATABLE_READ에서_탈퇴하면_예외이고_상태와_행이_그대로다() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement statement = connection.createStatement()) {
                // 다른 탈퇴 트리거(V11·V25·V29)도 같은 검사를 해서, 이 트랜잭션에서만 끄고 관심 아티스트 트리거 혼자 막는지 본다
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_withdrawal_delete_artist_profile");
                statement.execute(
                        "ALTER TABLE users DISABLE TRIGGER trg_users_erase_evidence_verification_wishes_on_withdrawal");
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_withdrawal_delete_audio_url_issuances");
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_erase_profile_image_on_withdrawal");
                statement.execute(
                        "ALTER TABLE users DISABLE TRIGGER trg_users_erase_performance_video_links_on_withdrawal");
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_erase_offers_on_withdrawal");
                assertThatThrownBy(() -> statement.executeUpdate(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + partner.getId() + "'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED")
                        .hasMessageContaining("repeatable read")
                        .hasMessageContaining("관심 아티스트 파기");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, partner.getId()))
                .isEqualTo("ACTIVE");
        assertThat(rows(partner)).isEqualTo(2);
    }

    private java.util.List<String> pairs() {
        return jdbcTemplate.queryForList(
                "SELECT event_partner_id || ' ' || artist_id FROM saved_artists", String.class);
    }

    private static String pair(User eventPartner, User savedArtist) {
        return eventPartner.getId() + " " + savedArtist.getId();
    }

    private static long count(Statement statement, String table) throws SQLException {
        try (ResultSet rows = statement.executeQuery("SELECT count(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
