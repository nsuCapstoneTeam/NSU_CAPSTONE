package com.nsu.capstone.recommendation.result;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** 즉시 추천 결과(02 §8.3). 재생 스위치가 꺼져 있으면 모든 표가 null이다. */
record InstantResult(boolean isPlaybackEnabled, List<Item> items) {

    /** 곡 하나와 그 재생 표. toString에서 표를 가린다. */
    record Item(RecommendationView.Item item, @Nullable String playbackToken) {

        @Override
        public String toString() {
            return "Item[item=" + item + ", playbackToken=" + (playbackToken == null ? "없음" : "가림") + "]";
        }
    }
}
