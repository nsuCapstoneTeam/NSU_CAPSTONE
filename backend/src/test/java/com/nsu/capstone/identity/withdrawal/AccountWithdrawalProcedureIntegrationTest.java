package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 탈퇴 파기 절차 {@code withdraw_account()}(ADR authentication/02 D1~D8). 사용자 API와 운영자 runbook이 같은 함수를 부른다. */
class AccountWithdrawalProcedureIntegrationTest extends AccountWithdrawalIntegrationTestBase {

    @Autowired
    private DataSource dataSource;

    @Test
    void 아티스트가_탈퇴하면_식별_정보를_대체하고_로그인_수단을_지운다() {
        User artist = seededArtist("artist");

        assertThat(withdraw(artist.getId())).isEqualTo("WITHDRAWN");

        Map<String, Object> user = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", artist.getId());
        assertThat(user.get("status")).isEqualTo("WITHDRAWN");
        assertThat(user.get("email")).isEqualTo("withdrawn:" + artist.getId());
        assertThat(user.get("phone")).isEqualTo("WITHDRAWN");
        assertThat(user.get("password_hash")).isNull();
        assertThat(count("oauth_accounts", "user_id", artist)).isZero();
    }

    @Test
    void 아티스트가_탈퇴하면_표마다_그_회원의_행만_지운다() {
        User artist = seededArtist("artist");
        User other = seededArtist("other");
        Map<String, Long> otherBefore = erasedRows(other);
        assertThat(erasedRows(artist).values()).as("지울 행이 표마다 있어야 한다").allMatch(rows -> rows > 0);

        withdraw(artist.getId());

        assertThat(erasedRows(artist).values()).containsOnly(0L);
        assertThat(erasedRows(other)).isEqualTo(otherBefore);
    }

    @Test
    void 아티스트의_곡은_탈퇴_사유로_지우고_본인확인_참조만_비운다() {
        User artist = seededArtist("artist");
        UUID live = jdbcTemplate.queryForObject(
                "SELECT id FROM music WHERE artist_id = ? AND deleted_at IS NULL", UUID.class, artist.getId());
        UUID deletedBefore = jdbcTemplate.queryForObject(
                "SELECT id FROM music WHERE artist_id = ? AND deleted_at IS NOT NULL", UUID.class, artist.getId());
        Map<String, Object> before = song(deletedBefore);

        withdraw(artist.getId());

        Map<String, Object> after = song(live);
        assertThat(after.get("deleted_at")).isNotNull();
        assertThat(after.get("deleted_reason")).isEqualTo("ACCOUNT_WITHDRAWN");
        assertThat(after.get("audio_revision")).isEqualTo(2L);
        assertThat(after.get("registration_identity_verification_id")).isNull();
        assertThat(after.get("registration_certificate_key"))
                .as("정리 작업이 지울 파일의 키는 남는다")
                .isNotNull();
        Map<String, Object> old = song(deletedBefore);
        assertThat(old.get("deleted_reason")).isEqualTo("ARTIST_DELETED");
        assertThat(old.get("deleted_at")).isEqualTo(before.get("deleted_at"));
        assertThat(old.get("audio_revision")).isEqualTo(before.get("audio_revision"));
        assertThat(old.get("registration_identity_verification_id")).isNull();
    }

    @Test
    void 댓글과_게시글은_행을_남기고_내용을_비운다() {
        User artist = seededArtist("artist");
        User other = seededArtist("other");

        withdraw(artist.getId());

        assertThat(jdbcTemplate.queryForMap("SELECT * FROM event_comments WHERE author_id = ?", artist.getId()))
                .containsEntry("body", null)
                .containsEntry("edited_at", null)
                .extractingByKey("deleted_at")
                .isNotNull();
        assertThat(jdbcTemplate.queryForMap("SELECT * FROM board_posts WHERE author_id = ?", artist.getId()))
                .containsEntry("title", null)
                .containsEntry("body", null)
                .containsEntry("request_hash", null)
                .extractingByKey("deleted_at")
                .isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM event_comments WHERE author_id = ? AND body IS NOT NULL",
                        Long.class,
                        other.getId()))
                .isOne();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM board_posts WHERE author_id = ? AND title IS NOT NULL",
                        Long.class,
                        other.getId()))
                .isOne();
    }

    @Test
    void 행사_담당자가_탈퇴하면_행사를_지우고_자유_입력_칸을_비우며_추천_결과는_남긴다() {
        User owner = seededEventPartner("owner");
        User other = seededEventPartner("other-owner");
        User artist = seededArtist("artist");
        saveArtist(owner, artist);
        saveArtist(other, artist);
        UUID liveEvent = jdbcTemplate.queryForObject(
                "SELECT id FROM events WHERE event_partner_id = ? AND deleted_at IS NULL", UUID.class, owner.getId());
        recommendationResult(liveEvent, owner, null);
        Object deletedAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM events WHERE event_partner_id = ? AND deleted_at IS NOT NULL",
                Object.class,
                owner.getId());

        withdraw(owner.getId());

        assertThat(jdbcTemplate.queryForList("SELECT * FROM events WHERE event_partner_id = ?", owner.getId()))
                .hasSize(2)
                .allSatisfy(event -> {
                    assertThat(event.get("deleted_at")).isNotNull();
                    assertThat(event.get("name")).isEqualTo("탈퇴한 회원의 행사");
                    assertThat(event.get("venue")).isEqualTo("-");
                    assertThat(event.get("description")).isEqualTo("");
                    assertThat(event)
                            .containsEntry("other_conditions", null)
                            .containsEntry("rehearsal", null)
                            .containsEntry("stage_size", null)
                            .containsEntry("microphones", null)
                            .containsEntry("instruments", null)
                            .containsEntry("idempotency_key", null)
                            .containsEntry("request_hash", null);
                    assertThat(event.get("region_code")).isEqualTo("11680");
                });
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM events WHERE event_partner_id = ? AND deleted_at = ?",
                        Long.class,
                        owner.getId(),
                        deletedAt))
                .as("이미 지운 행사의 삭제 시각은 그대로다")
                .isOne();
        assertThat(count("recommendation_results", "requested_by", owner)).isOne();
        assertThat(count("event_partner_profiles", "user_id", owner)).isZero();
        assertThat(count("saved_artists", "event_partner_id", owner)).isZero();
        assertThat(count("saved_artists", "event_partner_id", other)).isOne();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM events WHERE event_partner_id = ? AND name <> '탈퇴한 회원의 행사'",
                        Long.class,
                        other.getId()))
                .isEqualTo(2);
    }

    @Test
    void 정지만_하면_아무것도_지우지_않고_정지_계정도_탈퇴시킬_수_있다() {
        User artist = seededArtist("artist");
        changeStatus(artist, "SUSPENDED");
        assertThat(count("evidence_verifications", "artist_id", artist)).isOne();
        assertThat(count("evidence_verification_audit_events", "artist_id", artist))
                .isOne();

        assertThat(withdraw(artist.getId())).isEqualTo("WITHDRAWN");

        assertThat(count("evidence_verifications", "artist_id", artist)).isZero();
        assertThat(count("evidence_verification_audit_events", "artist_id", artist))
                .isZero();
    }

    @Test
    void 두_번_부르면_ALREADY_WITHDRAWN이고_없는_계정은_NOT_FOUND다() {
        User artist = seededArtist("artist");
        withdraw(artist.getId());
        Map<String, Object> before = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", artist.getId());

        assertThat(withdraw(artist.getId())).isEqualTo("ALREADY_WITHDRAWN");
        assertThat(withdraw(UUID.randomUUID())).isEqualTo("NOT_FOUND");

        assertThat(jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", artist.getId()))
                .isEqualTo(before);
    }

    @Test
    void 프로필_이미지_트리거가_돌지_않고_탈퇴_상태가_된_계정의_사진은_다시_부르면_대기열로_간다() {
        User artist = seededArtist("artist");
        String key = jdbcTemplate.queryForObject(
                "SELECT object_key FROM profile_images WHERE user_id = ?", String.class, artist.getId());
        // 상태 트리거 없이 상태만 바꾼 경우(운영자의 직접 UPDATE)를 만든다
        jdbcTemplate.execute("ALTER TABLE users DISABLE TRIGGER trg_users_erase_profile_image_on_withdrawal");
        try {
            changeStatus(artist, "WITHDRAWN");
        } finally {
            jdbcTemplate.execute("ALTER TABLE users ENABLE TRIGGER trg_users_erase_profile_image_on_withdrawal");
        }
        assertThat(count("profile_images", "user_id", artist)).isOne();

        assertThat(withdraw(artist.getId())).isEqualTo("ALREADY_WITHDRAWN");

        assertThat(count("profile_images", "user_id", artist)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM profile_image_deletions WHERE object_key = ?", Long.class, key))
                .isOne();
    }

    @Test
    void 상태_트리거가_돌지_않고_탈퇴_상태가_된_계정의_프로필_재생_기록_관심_아티스트는_다시_부르면_지워진다() {
        User artist = seededArtist("artist");
        List<String> triggers = List.of(
                "trg_users_withdrawal_delete_artist_profile",
                "trg_users_withdrawal_delete_audio_url_issuances",
                "trg_users_erase_saved_artists_on_withdrawal",
                "trg_users_erase_offers_on_withdrawal",
                "trg_users_erase_evidence_verification_wishes_on_withdrawal");
        triggers.forEach(trigger -> jdbcTemplate.execute("ALTER TABLE users DISABLE TRIGGER " + trigger));
        try {
            changeStatus(artist, "WITHDRAWN");
        } finally {
            triggers.forEach(trigger -> jdbcTemplate.execute("ALTER TABLE users ENABLE TRIGGER " + trigger));
        }
        assertThat(count("artist_profiles", "user_id", artist)).isOne();
        assertThat(count("audio_url_issuances", "user_id", artist)).isPositive();
        assertThat(count("saved_artists", "artist_id", artist)).isPositive();
        assertThat(erasedRows(artist).get("offers")).isPositive();
        assertThat(count("evidence_verification_wishes", "artist_id", artist)).isPositive();

        assertThat(withdraw(artist.getId())).isEqualTo("ALREADY_WITHDRAWN");

        assertThat(count("artist_profiles", "user_id", artist)).isZero();
        assertThat(count("audio_url_issuances", "user_id", artist)).isZero();
        assertThat(count("saved_artists", "artist_id", artist)).isZero();
        assertThat(erasedRows(artist).get("offers")).isZero();
        assertThat(count("evidence_verification_wishes", "artist_id", artist)).isZero();
    }

    @Test
    void 상태만_WITHDRAWN으로_바꾼_계정에_부르면_남은_데이터를_지운다() {
        User artist = seededArtist("artist");
        changeStatus(artist, "WITHDRAWN");

        assertThat(withdraw(artist.getId())).isEqualTo("ALREADY_WITHDRAWN");

        assertThat(erasedRows(artist).values()).containsOnly(0L);
        assertThat(jdbcTemplate.queryForObject("SELECT email FROM users WHERE id = ?", String.class, artist.getId()))
                .isEqualTo("withdrawn:" + artist.getId());
    }

    @Test
    void 같은_이메일과_소셜_계정으로_다시_가입하면_새_회원이고_이전_데이터를_이어받지_않는다() {
        User before = seededArtist("artist");
        String providerUserId = jdbcTemplate.queryForObject(
                "SELECT provider_user_id FROM oauth_accounts WHERE user_id = ?", String.class, before.getId());
        withdraw(before.getId());

        User again = newUser(UserRole.ARTIST, "artist@example.com");
        jdbcTemplate.update("""
                INSERT INTO oauth_accounts (id, user_id, provider, provider_user_id, created_at)
                VALUES (?, ?, 'GOOGLE', ?, now())
                """, uuidV7Generator.generate(), again.getId(), providerUserId);

        assertThat(again.getId()).isNotEqualTo(before.getId());
        assertThat(count("oauth_accounts", "user_id", again)).isOne();
        assertThat(count("artist_profiles", "user_id", again)).isZero();
        assertThat(count("music", "artist_id", again)).isZero();
        assertThat(status(before)).isEqualTo("WITHDRAWN");
    }

    /** 행사 이름은 회원이 적는 값이라 처리한 행인지 이름으로 가리면 안 된다. */
    @Test
    void 이름이_대체값과_같은_삭제한_행사도_비우고_다시_부르면_행사를_또_고치지_않는다() {
        User owner = seededEventPartner("owner");
        jdbcTemplate.update("UPDATE events SET name = '탈퇴한 회원의 행사' WHERE event_partner_id = ?", owner.getId());

        withdraw(owner.getId());
        List<Map<String, Object>> first = eventsOf(owner);
        withdraw(owner.getId());

        assertThat(first)
                .hasSize(2)
                .allSatisfy(event -> assertThat(event)
                        .containsEntry("description", "")
                        .containsEntry("venue", "-")
                        .containsEntry("other_conditions", null)
                        .containsEntry("idempotency_key", null));
        assertThat(eventsOf(owner)).isEqualTo(first);
    }

    /** runbook처럼 부른 쪽이 상한을 정하지 않아도 잠금을 끝없이 기다리지 않고, 세션의 search_path에 기대지 않는다. */
    @Test
    void 잠금_상한이_없으면_5초를_걸고_search_path를_고정한다() throws Exception {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL lock_timeout = 0");
                statement.execute("SELECT withdraw_account('" + UUID.randomUUID() + "'::uuid)");
                try (ResultSet row = statement.executeQuery("SHOW lock_timeout")) {
                    assertThat(row.next()).isTrue();
                    assertThat(row.getString(1)).isEqualTo("5s");
                }
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT array_to_string(proconfig, ';') FROM pg_proc WHERE proname = 'withdraw_account'",
                        String.class))
                .contains("search_path=pg_catalog, public, pg_temp");
    }

    private List<Map<String, Object>> eventsOf(User owner) {
        // 배열 칸(PgArray)은 객체가 달라 같은 값도 다르게 나오므로 행 전체를 문자열로 비교한다
        return jdbcTemplate
                .queryForList(
                        "SELECT e.*, genres::text AS genres_text FROM events e WHERE event_partner_id = ? ORDER BY id",
                        owner.getId())
                .stream()
                .map(row -> {
                    row.remove("genres");
                    return row;
                })
                .toList();
    }

    @Test
    void 탈퇴한_계정은_다른_상태로_되돌릴_수_없다() {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        withdraw(artist.getId());

        for (String status : new String[] {"ACTIVE", "SUSPENDED"}) {
            assertThatThrownBy(() -> changeStatus(artist, status))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        }
    }

    @Test
    void READ_COMMITTED가_아니면_예외이고_아무것도_바뀌지_않는다() throws Exception {
        User artist = seededArtist("artist");
        Map<String, Long> before = erasedRows(artist);

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            int original = connection.getTransactionIsolation();
            try {
                connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                assertThatThrownBy(() -> statement.execute("SELECT withdraw_account('" + artist.getId() + "'::uuid)"))
                        .hasMessageContaining("READ COMMITTED");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(original);
                connection.setAutoCommit(true);
            }
        }

        assertThat(erasedRows(artist)).isEqualTo(before);
        assertThat(status(artist)).isEqualTo("ACTIVE");
    }

    @Test
    void 중간에_실패하면_전체가_롤백된다() {
        User artist = seededArtist("artist");
        Map<String, Long> before = erasedRows(artist);
        jdbcTemplate.execute("""
                CREATE FUNCTION fail_board_update() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION '시험용 실패'; END $$""");
        try {
            jdbcTemplate.execute("CREATE TRIGGER trg_test_fail BEFORE UPDATE ON board_posts"
                    + " FOR EACH ROW EXECUTE FUNCTION fail_board_update()");

            assertThatThrownBy(() -> withdraw(artist.getId())).hasStackTraceContaining("시험용 실패");
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_test_fail ON board_posts");
            jdbcTemplate.execute("DROP FUNCTION fail_board_update()");
        }

        assertThat(status(artist)).isEqualTo("ACTIVE");
        assertThat(erasedRows(artist)).isEqualTo(before);
    }

    private Map<String, Object> song(UUID musicId) {
        return jdbcTemplate.queryForMap("SELECT * FROM music WHERE id = ?", musicId);
    }

    private String status(User user) {
        return jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, user.getId());
    }

    /** 아티스트 탈퇴가 행을 지우는 표별 그 회원의 행 수 */
    private Map<String, Long> erasedRows(User artist) {
        Map<String, Long> rows = new LinkedHashMap<>();
        for (String table : new String[] {"oauth_accounts", "user_terms_agreements"}) {
            rows.put(table, count(table, "user_id", artist));
        }
        for (String table : new String[] {
            "artist_profiles",
            "artist_schedules",
            "identity_verifications",
            "identity_verification_attempts",
            "audio_url_issuances",
            "profile_images"
        }) {
            rows.put(table, count(table, "user_id", artist));
        }
        for (String table : new String[] {
            "external_accounts",
            "external_account_works",
            "external_account_audit_events",
            "evidence_verifications",
            "evidence_verification_audit_events",
            "evidence_verification_wishes",
            "ai_analysis_consents",
            "ai_recommendation_revisions",
            "saved_artists"
        }) {
            rows.put(table, count(table, "artist_id", artist));
        }
        // 섭외 건은 당사자 열이 둘이다(보낸 쪽과 받은 쪽을 가리지 않고 지운다)
        rows.put(
                "offers",
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM offers WHERE event_partner_id = ? OR artist_id = ?",
                        Long.class,
                        artist.getId(),
                        artist.getId()));
        return rows;
    }
}
