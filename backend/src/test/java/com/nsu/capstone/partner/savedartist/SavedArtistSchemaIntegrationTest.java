package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

/** 저장과 DB(계약 18 §10 "저장과 DB"). */
class SavedArtistSchemaIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 기본_키() {
        insertRow(partner, artist);

        assertThatThrownBy(() -> insertRow(partner, artist))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
        assertThat(rows(partner)).isOne();
    }

    @Test
    void 삽입_가드_EVENT_PARTNER_쪽이_ACTIVE_EVENT_PARTNER가_아니면_거절한다() {
        User suspended = newUser(UserRole.EVENT_PARTNER, "suspended@example.com");
        changeStatus(suspended, "SUSPENDED");
        User withdrawn = newUser(UserRole.EVENT_PARTNER, "withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");
        User otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");

        for (User eventPartner : new User[] {suspended, withdrawn, otherArtist}) {
            assertCheckViolation(eventPartner, artist);
        }
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 삽입_가드_아티스트_쪽이_ACTIVE_ARTIST가_아니면_거절한다() {
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        changeStatus(suspended, "SUSPENDED");
        User withdrawn = newUser(UserRole.ARTIST, "withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");

        for (User savedArtist : new User[] {suspended, withdrawn, otherPartner}) {
            assertCheckViolation(partner, savedArtist);
        }
        assertThat(rows(partner)).isZero();
    }

    @Test
    void 삽입_가드_둘_다_ACTIVE이고_역할이_맞으면_들어간다() {
        insertRow(partner, artist);

        assertThat(rows(partner)).isOne();
    }

    @Test
    void 삽입_가드_임시_users에_ACTIVE_행을_둔_연결에서도_거절한다() throws Exception {
        changeStatus(artist, "SUSPENDED");

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("CREATE TEMP TABLE users (id uuid, role text, status text)");
                statement.execute("INSERT INTO pg_temp.users VALUES ('" + partner.getId()
                        + "', 'EVENT_PARTNER', 'ACTIVE'), ('" + artist.getId() + "', 'ARTIST', 'ACTIVE')");
                statement.execute("SET search_path = pg_temp, public");

                assertThatThrownBy(() -> statement.executeUpdate(
                                "INSERT INTO public.saved_artists (event_partner_id, artist_id, saved_at) VALUES ('"
                                        + partner.getId() + "', '" + artist.getId() + "', now())"))
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("23514"));
            } finally {
                statement.execute("RESET search_path");
                statement.execute("DROP TABLE IF EXISTS pg_temp.users");
            }
        }
        assertThat(rows(partner)).isZero();
    }

    @Test
    void 쌍_고정_EVENT_PARTNER나_아티스트를_바꾸는_UPDATE는_거절한다() {
        insertRow(partner, artist);
        User otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE saved_artists SET artist_id = ? WHERE event_partner_id = ?",
                        otherArtist.getId(),
                        partner.getId()))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE saved_artists SET event_partner_id = ? WHERE artist_id = ?",
                        otherPartner.getId(),
                        artist.getId()))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThat(jdbcTemplate.queryForList(
                        "SELECT event_partner_id || ' ' || artist_id FROM saved_artists", String.class))
                .containsExactly(partner.getId() + " " + artist.getId());
    }

    @Test
    void 쌍_고정_saved_at만_바꾸거나_같은_값을_넣은_UPDATE는_성공한다() {
        insertRow(partner, artist);

        int changed = jdbcTemplate.update(
                "UPDATE saved_artists SET saved_at = now() - INTERVAL '1 day', event_partner_id = ?, artist_id = ?"
                        + " WHERE event_partner_id = ?",
                partner.getId(),
                artist.getId(),
                partner.getId());

        assertThat(changed).isOne();
    }

    @Test
    void 인덱스_트리거의_잠금과_삭제_문장은_순차_스캔을_하지_않는다() throws Exception {
        insertRow(partner, artist);
        String id = "'" + partner.getId() + "'";

        assertThat(explain("SELECT 1 FROM saved_artists WHERE event_partner_id = " + id + " OR artist_id = " + id
                        + " ORDER BY event_partner_id, artist_id FOR UPDATE"))
                .doesNotContain("Seq Scan")
                .contains("saved_artists_artist_id_idx");
        assertThat(explain("DELETE FROM saved_artists WHERE event_partner_id = " + id + " OR artist_id = " + id))
                .doesNotContain("Seq Scan")
                .contains("saved_artists_artist_id_idx");
    }

    @Test
    void 인덱스_목록_SQL은_정렬과_같은_순서의_인덱스를_쓴다() throws Exception {
        // 계획은 통계에 따라 달라진다. 행이 한두 개면 users부터 훑는 계획이 싸서, EVENT_PARTNER마다 저장이 많은 분포를 만들고 통계를 갱신한다
        for (int i = 0; i < 150; i++) {
            newUser(UserRole.ARTIST, "index-artist-" + i + "@example.com");
        }
        for (int i = 0; i < 3; i++) {
            newUser(UserRole.EVENT_PARTNER, "index-partner-" + i + "@example.com");
        }
        jdbcTemplate.update("""
                INSERT INTO saved_artists (event_partner_id, artist_id, saved_at)
                SELECT p.id, a.id, now() - make_interval(mins => (random() * 100000)::int)
                FROM users p CROSS JOIN users a
                WHERE p.role = 'EVENT_PARTNER' AND a.role = 'ARTIST'""");
        jdbcTemplate.execute("ANALYZE users");
        jdbcTemplate.execute("ANALYZE saved_artists");

        assertThat(explain("SELECT s.artist_id, s.saved_at FROM saved_artists s JOIN users u ON u.id = s.artist_id"
                        + " WHERE s.event_partner_id = '" + partner.getId()
                        + "' AND u.role = 'ARTIST' AND u.status = 'ACTIVE'"
                        + " ORDER BY s.saved_at DESC, s.artist_id DESC LIMIT 20 OFFSET 0"))
                .contains("saved_artists_event_partner_saved_at_idx")
                .doesNotContain("Seq Scan");
    }

    private String explain(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL enable_seqscan = off");
                StringBuilder plan = new StringBuilder();
                try (java.sql.ResultSet rows = statement.executeQuery("EXPLAIN " + sql)) {
                    while (rows.next()) {
                        plan.append(rows.getString(1)).append('\n');
                    }
                }
                return plan.toString();
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }
    }

    private void assertCheckViolation(User eventPartner, User savedArtist) {
        assertThatThrownBy(() -> insertRow(eventPartner, savedArtist))
                .as("%s → %s", eventPartner.getEmail(), savedArtist.getEmail())
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
    }
}
