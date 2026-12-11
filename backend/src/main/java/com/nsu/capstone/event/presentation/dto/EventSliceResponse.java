package com.nsu.capstone.event.presentation.dto;

import com.nsu.capstone.event.application.EventSlice;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 행사 찾기 응답(15 §5). 원소는 상세 조회의 응답과 같다. */
public record EventSliceResponse(
        List<EventResponse> items,
        @Schema(types = {"string", "null"}) String nextCursor) {

    public static EventSliceResponse from(EventSlice slice) {
        return new EventSliceResponse(
                slice.items().stream().map(EventResponse::from).toList(), slice.nextCursor());
    }
}
