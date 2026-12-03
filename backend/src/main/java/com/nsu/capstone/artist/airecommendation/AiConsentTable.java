package com.nsu.capstone.artist.airecommendation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** AI 분석 동의 표와 상태 뷰의 SQL은 이 파일에만 둔다(API 13 §10 경계). */
@Repository
@RequiredArgsConstructor
class AiConsentTable {

    private final JdbcClient jdbc;

    /** 한 문장이라 동의, 판정, 이유, revision이 같은 순간의 값이다. 아티스트의 users 행이 있어야 한다. */
    AiRecommendationState read(UUID artistId) {
        return jdbc.sql("""
                        SELECT s.is_account_active, s.has_recommendable_music,
                               s.artist_id IN (SELECT artist_id FROM ai_recommendation_enabled_artists) AS is_enabled,
                               c.consent_version, c.consented_at, COALESCE(r.revision, 0) AS revision
                        FROM ai_recommendation_status s
                        LEFT JOIN ai_analysis_consents c ON c.artist_id = s.artist_id AND c.ended_at IS NULL
                        LEFT JOIN ai_recommendation_revisions r ON r.artist_id = s.artist_id
                        WHERE s.artist_id = :artistId""")
                .param("artistId", artistId)
                .query((rs, row) -> toState(rs))
                .single();
    }

    private static AiRecommendationState toState(ResultSet rs) throws SQLException {
        String version = rs.getString("consent_version");
        AiRecommendationState.Consent consent = version == null
                ? null
                : new AiRecommendationState.Consent(
                        version, rs.getObject("consented_at", OffsetDateTime.class).toInstant());
        return AiRecommendationState.of(
                consent,
                rs.getBoolean("is_account_active"),
                rs.getBoolean("has_recommendable_music"),
                rs.getBoolean("is_enabled"),
                rs.getLong("revision"));
    }
}
