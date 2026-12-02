package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 02 §1.2 검사를 통과한 AI 순위. 리스트 순서가 rank다(rank = index + 1). */
record Ranking(String resultVersion, List<RankedMusic> entries) {

    private static final Pattern RESULT_VERSION = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    static Ranking fromAi(List<EligibleMusic> sent, AiMusicSearch.WireResponse wire, int resultLimit) {
        requireResultVersion(wire.resultVersion());
        int expected = Math.min(sent.size(), resultLimit);
        if (wire.results() == null || wire.results().size() != expected) {
            throw new InvalidAiResponseException("AI 응답의 곡 수가 다르다: 기대 " + expected);
        }
        Map<UUID, EligibleMusic> sentById =
                sent.stream().collect(Collectors.toMap(EligibleMusic::musicId, Function.identity()));
        List<RankedMusic> entries = wire.results().stream()
                .map(result -> new RankedMusic(requireSent(sentById, result), requireSimilarity(result)))
                .toList();
        for (int index = 0; index < entries.size(); index++) {
            if (!Objects.equals(wire.results().get(index).rank(), index + 1)) {
                throw new InvalidAiResponseException("AI 응답의 rank가 1부터 배열 순서와 같지 않다");
            }
        }
        for (int index = 1; index < entries.size(); index++) {
            if (entries.get(index).similarity() > entries.get(index - 1).similarity()) {
                throw new InvalidAiResponseException("AI 응답의 musicSimilarity가 내림차순이 아니다");
            }
        }
        if (entries.stream().map(entry -> entry.music().musicId()).distinct().count() != entries.size()) {
            throw new InvalidAiResponseException("AI 응답에 같은 곡이 두 번 있다");
        }
        return new Ranking(wire.resultVersion(), entries);
    }

    private static EligibleMusic requireSent(Map<UUID, EligibleMusic> sentById, AiMusicSearch.WireResult result) {
        EligibleMusic music = sentById.get(result.musicId());
        if (music == null || !Objects.equals(music.audioRevision(), result.audioRevision())) {
            throw new InvalidAiResponseException("AI 응답에 보내지 않은 곡이 있다");
        }
        return music;
    }

    private static double requireSimilarity(AiMusicSearch.WireResult result) {
        Double similarity = result.musicSimilarity();
        // NaN은 어떤 비교도 참이 아니라서 부정형으로 검사한다.
        if (similarity == null || !(similarity >= 0 && similarity <= 100)) {
            throw new InvalidAiResponseException("AI 응답의 musicSimilarity가 0~100 숫자가 아니다");
        }
        return similarity;
    }

    private static void requireResultVersion(String resultVersion) {
        if (resultVersion == null || !RESULT_VERSION.matcher(resultVersion).matches()) {
            throw new InvalidAiResponseException("AI 응답의 resultVersion 형식이 틀렸다");
        }
    }
}
