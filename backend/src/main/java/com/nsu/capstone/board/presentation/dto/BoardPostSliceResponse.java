package com.nsu.capstone.board.presentation.dto;

import com.nsu.capstone.board.application.BoardPostSlice;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 게시글 목록 한 쪽(14 게시판 API §13.1). 전체 수는 주지 않는다. */
public record BoardPostSliceResponse(
        List<BoardPostResponse> items,
        @Schema(types = {"string", "null"}) @Nullable String nextCursor) {

    public static BoardPostSliceResponse from(BoardPostSlice slice) {
        return new BoardPostSliceResponse(
                slice.items().stream().map(BoardPostResponse::from).toList(), slice.nextCursor());
    }
}
