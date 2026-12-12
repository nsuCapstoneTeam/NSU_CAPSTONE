package com.nsu.capstone.board.application;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** 목록 한 쪽. {@code nextCursor}가 null이면 더 볼 글이 없다(14 게시판 API §13.1). */
public record BoardPostSlice(
        List<BoardPostView> items, @Nullable String nextCursor) {}
