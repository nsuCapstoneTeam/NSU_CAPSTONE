package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.admin.auth.OperatorLogin;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataIntegrityViolationException;

/** `OperatorLogin`, 운영자 표의 CHECK, 증빙 감사의 `operator` CHECK는 같은 표본에 같은 판정을 낸다(ADR admin_system/00 13번). */
class AdminOperatorLoginContractTest extends AdminIntegrationTestBase {

    static Stream<Arguments> samples() {
        return Stream.of(
                Arguments.of("octocat", true),
                Arguments.of("A-b-9", true),
                Arguments.of("a", true),
                Arguments.of("-", true),
                Arguments.of("a".repeat(39), true),
                Arguments.of("a".repeat(40), false),
                Arguments.of("", false),
                Arguments.of("CHANGE_ME", false),
                Arguments.of("a b", false),
                Arguments.of("a.b", false),
                Arguments.of("octocat\n", false),
                Arguments.of("김동엽", false),
                Arguments.of("ｏｃｔｏ", false));
    }

    @ParameterizedTest
    @MethodSource("samples")
    void 표본마다_세_곳의_판정이_같다(String login, boolean allowed) {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        assertThat(acceptedByType(login)).as("OperatorLogin").isEqualTo(allowed);
        assertThat(accepted(() -> jdbcTemplate.update(
                        "INSERT INTO admin_operators (login, created_at) VALUES (?, now())", login)))
                .as("ck_admin_operators_login")
                .isEqualTo(allowed);
        assertThat(accepted(() -> jdbcTemplate.update(
                        "INSERT INTO evidence_verification_audit_events (id, artist_id, evidence_verification_id,"
                                + " verification_type, event_type, operator, occurred_at)"
                                + " VALUES (?, ?, ?, 'OFFICIAL_ACTIVITY', 'GRANTED', ?, now())",
                        uuidV7Generator.generate(),
                        artist.getId(),
                        uuidV7Generator.generate(),
                        login)))
                .as("ck_evidence_verification_audit_events_operator")
                .isEqualTo(allowed);
    }

    private static boolean acceptedByType(String login) {
        try {
            new OperatorLogin(login);
            return true;
        } catch (IllegalArgumentException rejected) {
            assertThat(rejected).hasMessage("운영자 아이디 형식이 올바르지 않다");
            return false;
        }
    }

    private static boolean accepted(Runnable insert) {
        try {
            insert.run();
            return true;
        } catch (DataIntegrityViolationException rejected) {
            return false;
        }
    }

    @Test
    void 대소문자만_다른_아이디는_같은_운영자라_두_번_등록되지_않는다() {
        jdbcTemplate.update("INSERT INTO admin_operators (login, created_at) VALUES ('octocat', now())");

        assertThat(accepted(() -> jdbcTemplate.update(
                        "INSERT INTO admin_operators (login, created_at) VALUES ('OctoCat', now())")))
                .isFalse();
    }
}
