package com.nsu.capstone.comment.application;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** event_comments 한 행. 지운 댓글은 {@code body}와 {@code editedAt}이 비어 있다. */
record EventComment(
        UUID id,
        UUID eventId,
        @Nullable UUID parentId,
        UUID authorId,
        @Nullable String body,
        Instant createdAt,
        @Nullable Instant editedAt,
        @Nullable Instant deletedAt) {}
