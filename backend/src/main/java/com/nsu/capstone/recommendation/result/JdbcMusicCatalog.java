package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Repository;

// shortcut: NSU-89 머지 전 임시 빈 결과, §15 6단계에서 SQL로 바꾼다
@Repository
class JdbcMusicCatalog implements MusicCatalog {

    @Override
    public List<MusicCandidate> activeCandidates() {
        return List.of();
    }

    @Override
    public Map<UUID, MusicFacts> facts(Collection<UUID> musicIds) {
        return Map.of();
    }
}
