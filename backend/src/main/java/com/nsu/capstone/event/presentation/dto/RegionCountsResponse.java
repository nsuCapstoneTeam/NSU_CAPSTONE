package com.nsu.capstone.event.presentation.dto;

import com.nsu.capstone.event.application.RegionCounts;
import java.util.List;

public record RegionCountsResponse(long total, List<RegionCount> regions) {

    public record RegionCount(String regionCode, long count) {}

    public static RegionCountsResponse from(RegionCounts counts) {
        return new RegionCountsResponse(
                counts.total(),
                counts.regions().stream()
                        .map(region -> new RegionCount(region.regionCode(), region.count()))
                        .toList());
    }
}
