package com.nsu.capstone.event.application;

import java.util.List;

/** 지역별 행사 수(15 §6). `regions`는 행사가 있는 시·군·구만 코드 오름차순으로 담고, `total`은 그 합이다. */
public record RegionCounts(long total, List<RegionCount> regions) {

    public static RegionCounts of(List<RegionCount> regions) {
        return new RegionCounts(regions.stream().mapToLong(RegionCount::count).sum(), regions);
    }

    public record RegionCount(String regionCode, long count) {}
}
