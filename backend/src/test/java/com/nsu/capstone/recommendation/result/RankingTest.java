package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.JsonNodeFactory;

class RankingTest {

    private static final int LIMIT = 100;

    private final EligibleMusic first = music(1);
    private final EligibleMusic second = music(2);

    @Test
    void keepsTheAiOrderAndCarriesTheEligibleMusic() {
        Ranking ranking = Ranking.fromAi(List.of(first, second), response(result(second, 1, 91.2), result(first, 2, 80.0)), LIMIT);

        assertThat(ranking.resultVersion()).isEqualTo("clap-v1");
        assertThat(ranking.entries())
                .containsExactly(new RankedMusic(second, 91.2), new RankedMusic(first, 80.0));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "has space", "한글", "v1/2"})
    void rejectsAResultVersionOutsideTheAgreedForm(String version) {
        assertRejected(List.of(first), new AiMusicSearch.WireResponse(version, List.of(result(first, 1, 50))));
    }

    @Test
    void acceptsAResultVersionOfSixtyFourCharactersAndRejectsSixtyFive() {
        Ranking.fromAi(
                List.of(first), new AiMusicSearch.WireResponse("a".repeat(64), List.of(result(first, 1, 50))), LIMIT);
        assertRejected(
                List.of(first), new AiMusicSearch.WireResponse("a".repeat(65), List.of(result(first, 1, 50))));
    }

    @Test
    void rejectsASongThatWasNotSent() {
        assertRejected(List.of(first), response(result(second, 1, 50)));
    }

    @Test
    void rejectsASentSongWithAnotherAudioRevision() {
        EligibleMusic otherRevision = new EligibleMusic(first.musicId(), 7, first.artistId(), first.passedConditions());

        assertRejected(List.of(first), response(result(otherRevision, 1, 50)));
    }

    @Test
    void rejectsTheSameSongTwice() {
        assertRejected(List.of(first, second), response(result(first, 1, 50), result(first, 2, 40)));
    }

    @Test
    void rejectsFewerSongsThanWereSent() {
        assertRejected(List.of(first, second), response(result(first, 1, 50)));
    }

    @Test
    void expectsExactlyTheResultLimitWhenMoreSongsWereSent() {
        AiMusicSearch.WireResponse one = response(result(first, 1, 50));
        AiMusicSearch.WireResponse two = response(result(first, 1, 50), result(second, 2, 40));

        assertThat(Ranking.fromAi(List.of(first, second), one, 1).entries()).hasSize(1);
        assertThatThrownBy(() -> Ranking.fromAi(List.of(first, second), two, 1))
                .isInstanceOf(InvalidAiResponseException.class);
    }

    @Test
    void rejectsRanksThatSkipANumber() {
        assertRejected(List.of(first, second), response(result(first, 1, 50), result(second, 3, 40)));
    }

    @Test
    void rejectsRanksThatDisagreeWithTheArrayOrder() {
        assertRejected(List.of(first, second), response(result(first, 2, 50), result(second, 1, 40)));
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.001, 100.001, Double.NaN, Double.POSITIVE_INFINITY})
    void rejectsASimilarityOutsideZeroToHundred(double similarity) {
        assertRejected(List.of(first), response(result(first, 1, similarity)));
    }

    @Test
    void rejectsAMissingSimilarity() {
        assertRejected(
                List.of(first),
                response(new AiMusicSearch.WireResult(
                        first.musicId(), first.audioRevision(), 1, null, JsonNodeFactory.instance.nullNode())));
    }

    @Test
    void rejectsSimilaritiesThatRise() {
        assertRejected(List.of(first, second), response(result(first, 1, 40), result(second, 2, 40.001)));
    }

    @Test
    void acceptsEqualSimilaritiesAndTheBounds() {
        Ranking ranking = Ranking.fromAi(
                List.of(first, second), response(result(second, 1, 100), result(first, 2, 100)), LIMIT);

        assertThat(ranking.entries()).extracting(RankedMusic::music).containsExactly(second, first);
        assertThat(Ranking.fromAi(List.of(first), response(result(first, 1, 0)), LIMIT).entries())
                .hasSize(1);
    }

    @Test
    void rejectsAMissingDetailsKey() {
        assertRejected(
                List.of(first),
                response(new AiMusicSearch.WireResult(first.musicId(), first.audioRevision(), 1, 50.0, null)));
    }

    @Test
    void rejectsDetailsThatAreNotNull() {
        assertRejected(
                List.of(first),
                response(new AiMusicSearch.WireResult(
                        first.musicId(), first.audioRevision(), 1, 50.0, JsonNodeFactory.instance.objectNode())));
    }

    @Test
    void rejectsAMissingResultListOrEntry() {
        assertRejected(List.of(first), new AiMusicSearch.WireResponse("clap-v1", null));
        assertRejected(
                List.of(first), new AiMusicSearch.WireResponse("clap-v1", Collections.singletonList(null)));
    }

    @Test
    void anEmptyRankingHasNoSongsAndNoResultVersion() {
        Ranking empty = Ranking.empty();

        assertThat(empty.resultVersion()).isNull();
        assertThat(empty.entries()).isEmpty();
    }

    @Test
    void retainsOnlySongsStillActiveAtTheSentRevisionInTheSameOrder() {
        EligibleMusic deleted = music(1);
        EligibleMusic revised = music(1);
        EligibleMusic inactive = music(1);
        EligibleMusic gone = music(1);
        EligibleMusic suspended = music(1);
        List<EligibleMusic> sent = List.of(first, deleted, revised, inactive, gone, suspended, second);
        AiMusicSearch.WireResult[] results = new AiMusicSearch.WireResult[sent.size()];
        for (int i = 0; i < results.length; i++) {
            results[i] = result(sent.get(i), i + 1, 90 - i);
        }
        Map<UUID, MusicFacts> now = new HashMap<>();
        now.put(first.musicId(), facts(first, false, OptionalLong.of(1), false));
        now.put(deleted.musicId(), facts(deleted, true, OptionalLong.of(1), false));
        now.put(revised.musicId(), facts(revised, false, OptionalLong.of(2), false));
        now.put(inactive.musicId(), facts(inactive, false, OptionalLong.empty(), false));
        // 정지와 AI 추천 끄기는 저장에서 빼지 않는다. 응답 조립이 뺀다(ADR §4.2).
        now.put(suspended.musicId(), facts(suspended, false, OptionalLong.of(1), true));
        now.put(second.musicId(), facts(second, false, OptionalLong.of(2), false));

        Ranking kept = Ranking.fromAi(sent, response(results), LIMIT).retainActive(now);

        assertThat(kept.entries()).extracting(RankedMusic::music).containsExactly(first, suspended, second);
        assertThat(kept.resultVersion()).isEqualTo("clap-v1");
    }

    private static void assertRejected(List<EligibleMusic> sent, AiMusicSearch.WireResponse wire) {
        assertThatThrownBy(() -> Ranking.fromAi(sent, wire, LIMIT)).isInstanceOf(InvalidAiResponseException.class);
    }

    private static MusicFacts facts(EligibleMusic music, boolean deleted, OptionalLong active, boolean suspended) {
        return new MusicFacts(
                music.musicId(),
                music.artistId(),
                "곡",
                deleted,
                active,
                RightsBasis.DECLARED,
                suspended,
                !suspended,
                Instant.EPOCH);
    }

    private static EligibleMusic music(long revision) {
        return new EligibleMusic(
                UUID.randomUUID(), revision, UUID.randomUUID(), List.of(EligibilityCondition.ACCOUNT_ACTIVE));
    }

    private static AiMusicSearch.WireResponse response(AiMusicSearch.WireResult... results) {
        return new AiMusicSearch.WireResponse("clap-v1", List.of(results));
    }

    private static AiMusicSearch.WireResult result(EligibleMusic music, int rank, double similarity) {
        return new AiMusicSearch.WireResult(
                music.musicId(), music.audioRevision(), rank, similarity, JsonNodeFactory.instance.nullNode());
    }
}
