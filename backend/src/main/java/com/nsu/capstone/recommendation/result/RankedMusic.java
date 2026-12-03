package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;

/** AI가 준 한 곡. EligibleMusic을 그대로 들어 artistId·passedConditions를 함께 둔다. */
record RankedMusic(EligibleMusic music, double similarity) {

    MusicRevision revision() {
        return new MusicRevision(music.musicId(), music.audioRevision());
    }
}
