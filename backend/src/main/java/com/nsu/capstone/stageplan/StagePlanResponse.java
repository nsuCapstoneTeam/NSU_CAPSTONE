package com.nsu.capstone.stageplan;

import io.swagger.v3.oas.annotations.media.Schema;

/** 도면이 없으면 stagePlan이 null이다. 주소는 저장소가 꺼졌거나 서명에 실패하면 null이다(계약 20 §3). */
record StagePlanResponse(@Schema(types = {"object", "null"}) StagePlan stagePlan) {

    record StagePlan(
            String contentType,
            int byteSize,
            @Schema(types = {"string", "null"}) StagePlanUrl url) {}

    static StagePlanResponse none() {
        return new StagePlanResponse(null);
    }

    static StagePlanResponse of(int byteSize, StagePlanUrl url) {
        return new StagePlanResponse(new StagePlan("image/jpeg", byteSize, url));
    }
}
