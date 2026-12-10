package com.nsu.capstone.event.recommendation;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.MusicConditions;

/**
 * 추천을 만들기 시작할 때 행사를 한 번 읽어 고정한 값(서버 협의 014 결정 4). Eligibility 입력,
 * 음악 조건, 지문을 모두 이 snapshot으로 만들어 결과와 지문이 같은 시점의 행사를 가리키게 한다.
 * 검색 문장은 conditions에서 {@code Keyphrase.of(conditions)}로만 만든다(ADR recommendation_search_input/00 결정 7).
 * conditions는 {@link Event#musicConditions()}로만 만든다(ADR event_management/05 결정 3).
 */
public record EventSnapshot(EligibilityInput eligibility, MusicConditions conditions, EventFingerprint fingerprint) {

    public static EventSnapshot of(Event event) {
        return new EventSnapshot(EligibilityInput.of(event), event.musicConditions(), EventFingerprint.of(event));
    }
}
