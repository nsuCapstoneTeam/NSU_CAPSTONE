package com.nsu.capstone.recommendation.eligibility.domain;

import com.nsu.capstone.event.domain.ArtistType;
import com.nsu.capstone.event.domain.Genre;
import java.util.Set;

/**
 * 판정에 쓰는 아티스트 프로필 값(NSU-12).
 *
 * @param performableRegionCodes 공연 가능지역 코드. 시·군·구(5자리)와 시·도(2자리)가 섞여 있다
 * @param feeMin 출연료 최소(원). 입력하지 않았으면 null
 * @param performanceTypes 공연 형태 목록
 * @param genres 아티스트가 고른 장르. 입력하지 않았으면 빈 집합이다. PRIVATE 행사 열람 판정만 쓰고 추천 Eligibility는 보지 않는다
 */
public record ArtistProfile(
    Set<String> performableRegionCodes,
    Long feeMin,
    Set<ArtistType> performanceTypes,
    Set<Genre> genres
) {
}
