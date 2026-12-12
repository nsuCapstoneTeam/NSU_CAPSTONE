package com.nsu.capstone.verification.evidence.wish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** 저장과 DB(계약 21 §10 "저장과 DB"). */
class EvidenceVerificationWishSchemaIntegrationTest extends EvidenceVerificationWishIntegrationTestBase {

    @Test
    void 기본_키() {
        insertRow(artist, "BUSINESS_REGISTRATION");

        assertThatThrownBy(() -> insertRow(artist, "BUSINESS_REGISTRATION"))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
        assertThat(rows(artist)).isOne();
    }

    @Test
    void 값_제약_세_값이_아니면_거절한다() {
        for (String type : new String[] {"COPYRIGHT", "IDENTITY", "business_registration", ""}) {
            assertThatThrownBy(() -> insertRow(artist, type))
                    .as(type)
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        }
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 삽입_가드_ACTIVE_ARTIST가_아니면_거절한다() {
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        changeStatus(suspended, "SUSPENDED");
        User withdrawn = newUser(UserRole.ARTIST, "withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");
        User eventPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");

        for (User user : new User[] {suspended, withdrawn, eventPartner}) {
            assertThatThrownBy(() -> insertRow(user, "BUSINESS_REGISTRATION"))
                    .as(user.getEmail())
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
            assertThat(rows(user)).isZero();
        }
    }

    @Test
    void 삽입_가드_ACTIVE_ARTIST면_들어간다() {
        insertRow(artist, "OFFICIAL_ACTIVITY");

        assertThat(rows(artist)).isOne();
    }

    @Test
    void 키_고정_아티스트나_항목을_바꾸는_UPDATE는_거절한다() {
        User otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");
        insertRow(artist, "BUSINESS_REGISTRATION");
        changeStatus(artist, "SUSPENDED");

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE evidence_verification_wishes SET artist_id = ? WHERE artist_id = ?",
                        otherArtist.getId(),
                        artist.getId()))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE evidence_verification_wishes SET verification_type = 'OFFICIAL_ACTIVITY'"
                                + " WHERE artist_id = ?",
                        artist.getId()))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThat(jdbcTemplate.queryForList(
                        "SELECT artist_id || ' ' || verification_type FROM evidence_verification_wishes", String.class))
                .containsExactly(artist.getId() + " BUSINESS_REGISTRATION");
    }

    @Test
    void 키_고정_wished_at만_바꾸거나_같은_키_값을_넣은_UPDATE는_성공한다() {
        insertRow(artist, "BUSINESS_REGISTRATION");

        int changed = jdbcTemplate.update(
                "UPDATE evidence_verification_wishes SET wished_at = now() - INTERVAL '1 day',"
                        + " artist_id = ?, verification_type = 'BUSINESS_REGISTRATION' WHERE artist_id = ?",
                artist.getId(),
                artist.getId());

        assertThat(changed).isOne();
    }

    @Test
    void 삽입_가드_임시_users에_ACTIVE_행을_둔_연결에서도_거절한다() throws Exception {
        changeStatus(artist, "SUSPENDED");

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("CREATE TEMP TABLE users (id uuid, role text, status text)");
                statement.execute("INSERT INTO pg_temp.users VALUES ('" + artist.getId() + "', 'ARTIST', 'ACTIVE')");
                statement.execute("SET search_path = pg_temp, public");

                assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO public.evidence_verification_wishes"
                                + " (artist_id, verification_type, wished_at) VALUES ('"
                                + artist.getId() + "', 'BUSINESS_REGISTRATION', now())"))
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("23514"));
            } finally {
                statement.execute("RESET search_path");
                statement.execute("DROP TABLE IF EXISTS pg_temp.users");
            }
        }
        assertThat(rows(artist)).isZero();
    }

    @Test
    void 값_집합_앱이_받는_값_V40_CHECK_V12_CHECK가_같다() {
        Set<String> app = Arrays.stream(EvidenceVerificationWishType.values())
                .map(Enum::name)
                .collect(Collectors.toSet());

        assertThat(checkValues("evidence_verification_wishes", "ck_evidence_verification_wishes_type"))
                .isEqualTo(app);
        assertThat(checkValues("evidence_verifications", "ck_evidence_verifications_type"))
                .isEqualTo(app);
    }

    private Set<String> checkValues(String table, String constraint) {
        String definition = jdbcTemplate.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid = ?::regclass AND conname = ?",
                String.class,
                table,
                constraint);
        Matcher matcher = Pattern.compile("'([A-Z_]+)'").matcher(definition);
        Set<String> values = new HashSet<>();
        while (matcher.find()) {
            values.add(matcher.group(1));
        }
        return values;
    }
}
