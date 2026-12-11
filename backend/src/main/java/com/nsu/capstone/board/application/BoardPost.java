package com.nsu.capstone.board.application;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 저장된 지우지 않은 게시글. {@code editedAt}은 고친 적이 없으면 null이다. */
record BoardPost(
        UUID id,
        UUID authorId,
        BoardCategory category,
        String title,
        String body,
        Instant createdAt,
        @Nullable Instant editedAt) {}
