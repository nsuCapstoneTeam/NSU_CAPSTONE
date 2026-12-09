package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 곡 표 SQL은 이 파일에만 둔다. 곡 쪽(NSU-89)의 타입은 쓰지 않고 표를 읽는다. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class JdbcMusicCatalog implements MusicCatalog {

    /** AI 추천에 참여하는 아티스트의 ID를 고르는 SQL. 판정은 NSU-201의 공개 뷰 하나가 정한다(SSOT AI-031, API 13 §6). */
    // shortcut: 아티스트 전체를 훑는 판정, 아티스트 1만 명 또는 재확인 한도에 근접하면 다시 본다
    private static final String AI_RECOMMENDATION_ENABLED_ARTISTS =
            "SELECT artist_id FROM ai_recommendation_enabled_artists";

    private final JdbcClient jdbc;

    /** 운영은 늘 {@link #AI_RECOMMENDATION_ENABLED_ARTISTS}다. 다른 조각을 받는 생성자는 시험 전용이다(곡 조건만 따로 본다). */
    private final String aiRecommendationEnabledArtists;

    @Autowired
    JdbcMusicCatalog(JdbcClient jdbc) {
        this(jdbc, AI_RECOMMENDATION_ENABLED_ARTISTS);
    }

    @Override
    public List<MusicCandidate> activeCandidates() {
        return jdbc.sql("""
                        SELECT m.id, r.audio_revision, m.artist_id, m.rights_basis,
                               m.suspended_at IS NOT NULL AS suspended
                        FROM music m
                        JOIN music_audio_revisions r ON r.music_id = m.id AND r.processing_status = 'ACTIVE'
                        WHERE m.deleted_at IS NULL AND m.artist_id IN (%s)
                        """.formatted(aiRecommendationEnabledArtists))
                .query((rs, row) -> new MusicCandidate(
                        rs.getObject("id", UUID.class),
                        rs.getLong("audio_revision"),
                        rs.getObject("artist_id", UUID.class),
                        RightsBasis.valueOf(rs.getString("rights_basis")),
                        rs.getBoolean("suspended")))
                .list();
    }

    @Override
    public Map<UUID, MusicFacts> facts(Collection<UUID> musicIds) {
        if (musicIds.isEmpty()) {
            return Map.of();
        }
        String[] ids = musicIds.stream().distinct().map(UUID::toString).toArray(String[]::new);
        return jdbc
                .sql("""
                        SELECT m.id, m.artist_id, m.title, m.deleted_at IS NOT NULL AS deleted, r.audio_revision,
                               m.rights_basis, m.suspended_at IS NOT NULL AS suspended, u.created_at,
                               -- IN은 뷰를 아티스트 전체로 판정한다. 상관 EXISTS라야 이 곡들의 아티스트만 읽는다
                               EXISTS (SELECT 1 FROM (%s) AS enabled (artist_id)
                                       WHERE enabled.artist_id = m.artist_id) AS recommendation_enabled
                        FROM music m
                        JOIN users u ON u.id = m.artist_id
                        LEFT JOIN music_audio_revisions r ON r.music_id = m.id AND r.processing_status = 'ACTIVE'
                        WHERE m.id = ANY(CAST(:ids AS uuid[]))
                        """.formatted(aiRecommendationEnabledArtists))
                .param("ids", ids)
                .query((rs, row) -> toFacts(rs))
                .list()
                .stream()
                .collect(Collectors.toUnmodifiableMap(MusicFacts::musicId, Function.identity()));
    }

    private static MusicFacts toFacts(ResultSet rs) throws SQLException {
        Long activeRevision = rs.getObject("audio_revision", Long.class);
        return new MusicFacts(
                rs.getObject("id", UUID.class),
                rs.getObject("artist_id", UUID.class),
                rs.getString("title"),
                rs.getBoolean("deleted"),
                activeRevision == null ? OptionalLong.empty() : OptionalLong.of(activeRevision),
                RightsBasis.valueOf(rs.getString("rights_basis")),
                rs.getBoolean("suspended"),
                rs.getBoolean("recommendation_enabled"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
