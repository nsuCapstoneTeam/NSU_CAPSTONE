package com.nsu.capstone.comment.application;

import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 호출자가 본 댓글 하나(10 행사 댓글 API §4). 필드 사이의 불변식도 §4에 있다. */
public record CommentView(
        UUID id,
        @Nullable UUID parentId,
        @Nullable String body,
        @Nullable Author author,
        boolean isMine,
        boolean isDeleted,
        Instant createdAt,
        @Nullable Instant editedAt,
        @Nullable Integer replyCount) {

    public record Author(UserRole role, @Nullable String name, boolean isEventOwner) {}
}
