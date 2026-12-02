package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 02 §1.2 검사를 통과한 AI 순위. 리스트 순서가 rank다(rank = index + 1). */
record Ranking(String resultVersion, List<RankedMusic> entries) {

    static Ranking fromAi(List<EligibleMusic> sent, AiMusicSearch.WireResponse wire, int resultLimit) {
        Map<UUID, EligibleMusic> sentById =
                sent.stream().collect(Collectors.toMap(EligibleMusic::musicId, Function.identity()));
        List<RankedMusic> entries = wire.results().stream()
                .map(result -> new RankedMusic(sentById.get(result.musicId()), result.musicSimilarity()))
                .toList();
        return new Ranking(wire.resultVersion(), entries);
    }
}
