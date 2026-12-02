package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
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
