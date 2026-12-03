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
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// shortcut: NSU-89 머지 전 임시 빈 결과, §15 6단계에서 SQL로 바꾼다
@Repository
@RequiredArgsConstructor
class JdbcMusicCatalog implements MusicCatalog {

    private final JdbcClient jdbc;

    @Override
    public List<MusicCandidate> activeCandidates() {
        return List.of();
    }

    @Override
    public Map<UUID, MusicFacts> facts(Collection<UUID> musicIds) {
        String[] ids = musicIds.stream().distinct().map(UUID::toString).toArray(String[]::new);
        return jdbc.sql("""
                        SELECT m.id, m.artist_id, m.title, m.deleted_at IS NOT NULL AS deleted, r.audio_revision,
                               m.rights_basis, m.suspended_at IS NOT NULL AS suspended, u.created_at
                        FROM music m
                        JOIN users u ON u.id = m.artist_id
                        LEFT JOIN music_audio_revisions r ON r.music_id = m.id AND r.processing_status = 'ACTIVE'
                        WHERE m.id = ANY(CAST(:ids AS uuid[]))
                        """).param("ids", ids).query((rs, row) -> toFacts(rs)).list().stream()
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
                false,
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
