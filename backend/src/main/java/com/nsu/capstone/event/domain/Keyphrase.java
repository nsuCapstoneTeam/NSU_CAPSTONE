package com.nsu.capstone.event.domain;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * AI에 보내는 영문 검색 문장, 그 문장을 만든 매핑 버전, 검증 판정. 셋이 같은 음악 조건에서 함께 나오도록 생성자를 열지
 * 않고 {@link #of(MusicConditions)}로만 만든다(ADR recommendation_search_input/00 결정 1·6, 01 결정 4).
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class Keyphrase {

    private final String text;
    private final int mappingVersion;
    private final boolean mappingVerified;

    public static Keyphrase of(MusicConditions conditions) {
        return new Keyphrase(
                KeyphraseVocabulary.sentence(conditions),
                KeyphraseVocabulary.MAPPING_VERSION,
                KeyphraseVocabulary.isVerified(
                        KeyphraseVocabulary.MAPPING_VERSION, KeyphraseVocabulary.VERIFIED_MAPPING_VERSION, conditions));
    }

    public String text() {
        return text;
    }

    public int mappingVersion() {
        return mappingVersion;
    }

    /** 검증된 매핑 버전으로, 그 버전의 검증 범위 안 선택만으로 만든 문장일 때만 true다. false면 AI를 부르지 않는다. */
    public boolean mappingVerified() {
        return mappingVerified;
    }
}
