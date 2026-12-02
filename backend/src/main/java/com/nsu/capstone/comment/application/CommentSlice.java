package com.nsu.capstone.comment.application;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** 목록 한 쪽. {@code nextCursor}가 null이면 더 볼 항목이 없다(10 행사 댓글 API §5.3). */
public record CommentSlice(
        List<CommentView> items, @Nullable String nextCursor) {}
