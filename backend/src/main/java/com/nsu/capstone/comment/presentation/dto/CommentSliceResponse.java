package com.nsu.capstone.comment.presentation.dto;

import com.nsu.capstone.comment.application.CommentSlice;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 댓글 목록 응답(10 행사 댓글 API §5). 전체 수는 주지 않는다. */
public record CommentSliceResponse(
        List<CommentResponse> items,
        @Schema(types = {"string", "null"}) @Nullable String nextCursor) {

    public static CommentSliceResponse from(CommentSlice slice) {
        return new CommentSliceResponse(
                slice.items().stream().map(CommentResponse::from).toList(), slice.nextCursor());
    }
}
