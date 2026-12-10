package com.nsu.capstone.artist.airecommendation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** AI 분석 동의 표와 상태 뷰의 SQL은 이 파일에만 둔다(API 13 §10 경계). */
@Repository
@RequiredArgsConstructor
class AiConsentTable {

    private static final String LOCK_WAIT_SQL = "SET LOCAL lock_timeout = '3s'";

    /** 계정 상태와 상관없이 users 행을 잠근다. 탈퇴·상태 변경은 이 트랜잭션이 끝날 때까지 기다린다. */
    private static final String LOCK_ACCOUNT_SQL = "SELECT id FROM users WHERE id = :artistId FOR SHARE";

    /** ID를 uuid로 바꿔 이어 붙여, 운영자가 대문자로 적어도 앱과 같은 잠금 키가 된다. */
    private static final String SETTING_KEY = "hashtextextended('ai_analysis_consent:' || CAST(:artistId AS uuid), 0)";

    private static final String LOCK_SETTING_SQL = "SELECT pg_advisory_xact_lock(" + SETTING_KEY + ")";

    private static final String LOCK_SETTING_SHARED_SQL = "SELECT pg_advisory_xact_lock_shared(" + SETTING_KEY + ")";

    /**
     * 열린 동의를 닫고 revision을 올리는 한 문장. 닫는 시각은 서버 시계가 어긋나도 동의 시각보다 이르지 않다. 탈퇴한 계정에는
     * 아무것도 쓰지 않는다. 탈퇴가 지운 행이 되살아나면 안 된다(API 13 §5). users 행을 잠근 뒤에 실행해야 그 판단이 바뀌지 않는다.
     * 쓴 revision을 돌려줘, 운영자가 따로 실행한 조회와 비교하지 않고 반영 여부를 안다.
     */
    private static final String WITHDRAW_SQL = """
            WITH account AS (
                SELECT id FROM users WHERE id = :artistId AND status <> 'WITHDRAWN'),
            closed AS (
                UPDATE ai_analysis_consents
                SET ended_at = GREATEST(consented_at, :endedAt), end_reason = 'WITHDRAWN'
                WHERE artist_id IN (SELECT id FROM account) AND ended_at IS NULL)
            INSERT INTO ai_recommendation_revisions (artist_id, revision)
            SELECT id, 1 FROM account
            ON CONFLICT (artist_id) DO UPDATE SET revision = ai_recommendation_revisions.revision + 1
            RETURNING revision""";

    /** 운영자 접속의 기본 격리 수준이 REPEATABLE READ면 잠금을 기다리기 전의 스냅숏 때문에 40001로 롤백된다. */
    private static final String OPERATOR_ISOLATION_SQL = "SET TRANSACTION ISOLATION LEVEL READ COMMITTED";

    /**
     * 격리 수준을 정한 뒤 끄기 트랜잭션이 실행하는 문장을 같은 순서로 이은 것. AiRecommendationSettings.turnOff의 순서를 바꾸면 함께
     * 바꾼다. 운영자 철회 runbook이 그대로 옮긴다(ADR ai_recommendation_optin/00 결정 11).
     */
    static final String WITHDRAWAL_SCRIPT = String.join(
                    ";\n",
                    "BEGIN",
                    OPERATOR_ISOLATION_SQL,
                    LOCK_WAIT_SQL,
                    LOCK_ACCOUNT_SQL,
                    LOCK_SETTING_SQL,
                    WITHDRAW_SQL,
                    "COMMIT")
            + ";";

    private static final String SUPERSEDE_SQL = """
            UPDATE ai_analysis_consents
            SET ended_at = GREATEST(consented_at, :endedAt), end_reason = 'SUPERSEDED'
            WHERE artist_id = :artistId AND ended_at IS NULL""";

    private static final String RAISE_REVISION_SQL = """
            INSERT INTO ai_recommendation_revisions (artist_id, revision) VALUES (:artistId, 1)
            ON CONFLICT (artist_id) DO UPDATE SET revision = ai_recommendation_revisions.revision + 1""";

    private final JdbcClient jdbc;

    /**
     * 이 트랜잭션이 잠금 하나를 기다리는 시간을 3초로 제한한다. SET LOCAL이라 이 트랜잭션에만 적용된다.
     * 트랜잭션 밖에서 부르면 아무것도 제한하지 못해 MANDATORY가 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void limitLockWait() {
        jdbc.sql(LOCK_WAIT_SQL).update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void lockAccount(UUID artistId) {
        jdbc.sql(LOCK_ACCOUNT_SQL).param("artistId", artistId).query(UUID.class).optional();
    }

    /** 같은 아티스트의 켜기·끄기를 한 줄로 세운다. users 행을 먼저 잠근 뒤에 부른다(API 13 §5 잠금 순서). */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockSetting(UUID artistId) {
        jdbc.sql(LOCK_SETTING_SQL)
                .param("artistId", artistId)
                .query((rs, row) -> 0)
                .single();
    }

    /** 켜기·끄기({@link #lockSetting})와만 서로 기다리고, 공유 잠금끼리는 기다리지 않는다. */
    void lockSettingShared(UUID artistId) {
        jdbc.sql(LOCK_SETTING_SHARED_SQL)
                .param("artistId", artistId)
                .query((rs, row) -> 0)
                .single();
    }

    void withdraw(UUID artistId, Instant endedAt) {
        // 문장이 행을 돌려주므로 update()는 PgJDBC가 거절한다. 탈퇴한 계정이면 0행이고, 앱은 돌려받은 값을 쓰지 않는다.
        jdbc.sql(WITHDRAW_SQL)
                .param("artistId", artistId)
                .param("endedAt", utc(endedAt))
                .query(Long.class)
                .optional();
    }

    void supersedeOpenConsent(UUID artistId, Instant endedAt) {
        jdbc.sql(SUPERSEDE_SQL)
                .param("artistId", artistId)
                .param("endedAt", utc(endedAt))
                .update();
    }

    void openConsent(UUID consentId, UUID artistId, String version, Instant consentedAt) {
        jdbc.sql("""
                        INSERT INTO ai_analysis_consents (id, artist_id, consent_version, consented_at)
                        VALUES (:id, :artistId, :version, :consentedAt)""")
                .param("id", consentId)
                .param("artistId", artistId)
                .param("version", version)
                .param("consentedAt", utc(consentedAt))
                .update();
    }

    void raiseRevision(UUID artistId) {
        jdbc.sql(RAISE_REVISION_SQL).param("artistId", artistId).update();
    }

    /** 한 문장이라 동의, 판정, 이유, revision이 같은 순간의 값이다. 아티스트의 users 행이 있어야 한다. */
    AiRecommendationState read(UUID artistId) {
        return jdbc.sql("""
                        SELECT s.is_account_active, s.has_recommendable_music,
                               EXISTS (SELECT 1 FROM ai_recommendation_enabled_artists e
                                       WHERE e.artist_id = s.artist_id) AS is_enabled,
                               c.consent_version, c.consented_at, COALESCE(r.revision, 0) AS revision
                        FROM ai_recommendation_status s
                        LEFT JOIN ai_analysis_consents c ON c.artist_id = s.artist_id AND c.ended_at IS NULL
                        LEFT JOIN ai_recommendation_revisions r ON r.artist_id = s.artist_id
                        WHERE s.artist_id = :artistId""")
                .param("artistId", artistId)
                .query((rs, row) -> toState(rs))
                .single();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static AiRecommendationState toState(ResultSet rs) throws SQLException {
        String version = rs.getString("consent_version");
        AiRecommendationState.Consent consent = version == null
                ? null
                : new AiRecommendationState.Consent(
                        version,
                        rs.getObject("consented_at", OffsetDateTime.class).toInstant());
        return AiRecommendationState.of(
                consent,
                rs.getBoolean("is_account_active"),
                rs.getBoolean("has_recommendable_music"),
                rs.getBoolean("is_enabled"),
                rs.getLong("revision"));
    }
}
