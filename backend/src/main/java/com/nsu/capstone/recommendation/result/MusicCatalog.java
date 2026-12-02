package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 곡 표를 읽는 유일한 창구. */
interface MusicCatalog {

    /** 삭제하지 않은 곡의 ACTIVE revision 하나씩, AI 추천을 켠 아티스트의 곡만. 자르지 않는다(02 §1). */
    List<MusicCandidate> activeCandidates();

    /** 주어진 곡의 지금 상태. 행이 없는 곡은 키가 없다. 빈 입력이면 SQL 없이 빈 Map. */
    Map<UUID, MusicFacts> facts(Collection<UUID> musicIds);
}
